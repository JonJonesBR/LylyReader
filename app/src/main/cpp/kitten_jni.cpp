#include <android/log.h>
#include <espeak-ng/espeak_ng.h>
#include <espeak-ng/speak_lib.h>
#include <jni.h>
#include <onnxruntime_cxx_api.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "KittenJni", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "KittenJni", __VA_ARGS__)

namespace {

constexpr int kLimiteClausulas = 4096;
constexpr int kDimEstilo = 256;
constexpr std::size_t kFadeMaximo = 120;

bool gEspeakPronto = false;

Ort::Env& ambienteOrt() {
    static Ort::Env env(ORT_LOGGING_LEVEL_WARNING, "lyly_kitten_tts");
    return env;
}

struct Sessao {
    std::unique_ptr<Ort::Session> sessao;
};

std::string paraString(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* utf = env->GetStringUTFChars(jstr, nullptr);
    if (!utf) return {};
    std::string resultado(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return resultado;
}

std::string paraBytes(JNIEnv* env, jbyteArray arr) {
    if (!arr) return {};
    const jsize n = env->GetArrayLength(arr);
    if (n <= 0) return {};
    std::string saida(static_cast<std::size_t>(n), '\0');
    env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte*>(saida.data()));
    return saida;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_espeakIniciar(
    JNIEnv* env, jclass, jstring caminhoDados, jstring voz) {
    const std::string dados = paraString(env, caminhoDados);
    const std::string nomeVoz = paraString(env, voz);
    if (!gEspeakPronto) {
        // API espeak_ng_* direta, como no Paradee: o espeak_Initialize clássico devolve a taxa de amostragem
        // mesmo quando os dados faltam (só imprime o erro), e a falha só aparecia depois, na síntese.
        espeak_ng_InitializePath(dados.empty() ? nullptr : dados.c_str());
        espeak_ng_ERROR_CONTEXT contexto = nullptr;
        const espeak_ng_STATUS status = espeak_ng_Initialize(&contexto);
        espeak_ng_ClearErrorContext(&contexto);
        if (status != ENS_OK) {
            const std::string erro = "espeak_ng_Initialize falhou (" +
                std::to_string(static_cast<int>(status)) + ") com dados em " + dados;
            LOGE("%s", erro.c_str());
            return env->NewStringUTF(erro.c_str());
        }
        if (espeak_ng_InitializeOutput(ENOUTPUT_MODE_SYNCHRONOUS, 0, nullptr) != ENS_OK) {
            LOGE("espeak_ng_InitializeOutput falhou");
            return env->NewStringUTF("espeak_ng_InitializeOutput falhou");
        }
        gEspeakPronto = true;
    }
    if (!nomeVoz.empty() && espeak_SetVoiceByName(nomeVoz.c_str()) != EE_OK) {
        return env->NewStringUTF("espeak_SetVoiceByName falhou");
    }
    return env->NewStringUTF("");
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_espeakFonemas(
    JNIEnv* env, jclass, jbyteArray textoUtf8) {
    const std::string entrada = paraBytes(env, textoUtf8);
    if (entrada.empty()) return env->NewByteArray(0);
    if (!gEspeakPronto) {
        LOGE("espeakFonemas chamado antes de espeakIniciar");
        return nullptr;
    }
    std::string saida;
    try {
        const void* ponteiro = entrada.data();
        for (int i = 0; ponteiro != nullptr && i < kLimiteClausulas; ++i) {
            const char* clausula = espeak_TextToPhonemes(
                &ponteiro, espeakCHARS_UTF8,
                espeakPHONEMES_IPA | espeakPHONEMES_TIE | ('^' << 8));
            if (clausula && *clausula) {
                if (!saida.empty()) saida += ' ';
                saida += clausula;
            }
        }
    } catch (const std::exception& e) {
        LOGE("exceção em espeakFonemas: %s", e.what());
        return nullptr;
    } catch (...) {
        LOGE("exceção desconhecida em espeakFonemas");
        return nullptr;
    }
    jbyteArray resultado = env->NewByteArray(static_cast<jsize>(saida.size()));
    if (resultado && !saida.empty()) {
        env->SetByteArrayRegion(
            resultado, 0, static_cast<jsize>(saida.size()),
            reinterpret_cast<const jbyte*>(saida.data()));
    }
    return resultado;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_criarSessaoOpcoes(
    JNIEnv* env,
    jclass,
    jstring caminhoModelo,
    jint threads,
    jboolean usarXnnpack,
    jboolean usarArena) {
    const std::string caminho = paraString(env, caminhoModelo);
    try {
        const int nThreads = threads > 0 ? threads : 1;
        Ort::SessionOptions opcoes;
        opcoes.SetIntraOpNumThreads(nThreads);
        opcoes.SetInterOpNumThreads(1);
        // Sem girar em falso antes de dormir: a síntese não gasta CPU que o áudio precisa.
        opcoes.AddConfigEntry("session.intra_op.allow_spinning", "0");
        opcoes.AddConfigEntry("session.inter_op.allow_spinning", "0");
        opcoes.AddConfigEntry("session.set_denormal_as_zero", "1");
        opcoes.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        if (usarArena) {
            opcoes.EnableCpuMemArena();
        } else {
            opcoes.DisableCpuMemArena();
        }
        if (usarXnnpack) {
            try {
                opcoes.AppendExecutionProvider(
                    "XNNPACK", {{"intra_op_num_threads", std::to_string(nThreads)}});
                LOGI("XNNPACK ativado com %d threads", nThreads);
            } catch (const Ort::Exception& e) {
                LOGE("XNNPACK indisponível (%s); seguindo em CPU", e.what());
            }
        }

        auto handle = std::make_unique<Sessao>();
        handle->sessao = std::make_unique<Ort::Session>(ambienteOrt(), caminho.c_str(), opcoes);
        return reinterpret_cast<jlong>(handle.release());
    } catch (const Ort::Exception& e) {
        LOGE("ORT não criou a sessão de %s: %s", caminho.c_str(), e.what());
        return 0;
    } catch (const std::exception& e) {
        LOGE("exceção ao criar a sessão de %s: %s", caminho.c_str(), e.what());
        return 0;
    } catch (...) {
        LOGE("exceção desconhecida ao criar a sessão de %s", caminho.c_str());
        return 0;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_criarSessao(
    JNIEnv* env, jclass cls, jstring caminhoModelo, jint threads) {
    return Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_criarSessaoOpcoes(
        env, cls, caminhoModelo, threads, JNI_FALSE, JNI_FALSE);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_sintetizar(
    JNIEnv* env,
    jclass,
    jlong h,
    jlongArray ids,
    jfloatArray style,
    jfloat speed,
    jboolean manterInicio) {
    auto* sessao = reinterpret_cast<Sessao*>(h);
    if (!sessao || !sessao->sessao || !ids || !style) return nullptr;
    const jsize nTokens = env->GetArrayLength(ids);
    const jsize nStyle = env->GetArrayLength(style);
    if (nTokens <= 0 || nStyle != kDimEstilo) return nullptr;

    static_assert(sizeof(jlong) == sizeof(int64_t), "jlong deve ter 64 bits");
    std::vector<int64_t> tokensVec(static_cast<std::size_t>(nTokens));
    env->GetLongArrayRegion(ids, 0, nTokens, reinterpret_cast<jlong*>(tokensVec.data()));

    std::vector<float> styleVec(kDimEstilo);
    env->GetFloatArrayRegion(style, 0, kDimEstilo, styleVec.data());

    try {
        Ort::MemoryInfo memoria = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        const int64_t formaIds[] = {1, static_cast<int64_t>(tokensVec.size())};
        const int64_t formaStyle[] = {1, kDimEstilo};
        const int64_t formaSpeed[] = {1};
        float speedValor = speed;

        const char* nomesEntrada[] = {"input_ids", "style", "speed"};
        std::vector<Ort::Value> entradas;
        entradas.reserve(3);
        entradas.push_back(Ort::Value::CreateTensor<int64_t>(
            memoria, tokensVec.data(), tokensVec.size(), formaIds, 2));
        entradas.push_back(Ort::Value::CreateTensor<float>(
            memoria, styleVec.data(), styleVec.size(), formaStyle, 2));
        entradas.push_back(Ort::Value::CreateTensor<float>(
            memoria, &speedValor, 1, formaSpeed, 1));

        const char* nomesSaida[] = {"waveform", "durations"};
        Ort::RunOptions opcoesRun;
        opcoesRun.AddConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0");
        std::vector<Ort::Value> saidas = sessao->sessao->Run(
            opcoesRun, nomesEntrada, entradas.data(), entradas.size(), nomesSaida, 2);
        if (saidas.size() < 2 || !saidas[0].IsTensor() || !saidas[1].IsTensor()) return nullptr;

        const float* dados = saidas[0].GetTensorData<float>();
        const std::size_t totalAmostras = saidas[0].GetTensorTypeAndShapeInfo().GetElementCount();
        const int64_t* duracoes = saidas[1].GetTensorData<int64_t>();
        const std::size_t totalDur = saidas[1].GetTensorTypeAndShapeInfo().GetElementCount();

        int64_t somaDur = 0;
        for (std::size_t i = 0; i < totalDur; ++i) {
            somaDur += std::max<int64_t>(0, duracoes[i]);
        }
        const std::size_t spf = std::max<std::size_t>(
            1, static_cast<std::size_t>(std::llround(
                   static_cast<double>(totalAmostras) / static_cast<double>(std::max<int64_t>(somaDur, 1)))));

        std::size_t lead = 0;
        if (!manterInicio && totalDur > 0 && duracoes[0] > 1) {
            lead = static_cast<std::size_t>(duracoes[0] - 1) * spf;
        }
        std::size_t trail = 0;
        if (totalDur > 0 && duracoes[totalDur - 1] > 1) {
            trail = static_cast<std::size_t>(duracoes[totalDur - 1] - 1) * spf;
        }

        std::size_t inicio = 0;
        std::size_t fim = totalAmostras;
        if (lead + trail + spf < totalAmostras) {
            inicio = lead;
            fim = totalAmostras - trail;
        }

        const std::size_t tamanho = fim - inicio;
        std::vector<float> audio(tamanho);
        for (std::size_t i = 0; i < tamanho; ++i) {
            audio[i] = std::clamp(dados[inicio + i], -1.0f, 1.0f);
        }

        const std::size_t fade = std::min(kFadeMaximo, tamanho / 8);
        if (fade > 1) {
            for (std::size_t i = 0; i < fade; ++i) {
                const float ganhoIn = static_cast<float>(i) / static_cast<float>(fade - 1);
                const float ganhoOut = static_cast<float>(fade - 1 - i) / static_cast<float>(fade - 1);
                audio[i] *= ganhoIn;
                audio[tamanho - fade + i] *= ganhoOut;
            }
        }

        jfloatArray resultado = env->NewFloatArray(static_cast<jsize>(tamanho));
        if (resultado && tamanho > 0) {
            env->SetFloatArrayRegion(resultado, 0, static_cast<jsize>(tamanho), audio.data());
        }
        return resultado;
    } catch (const Ort::Exception& e) {
        LOGE("ORT falhou em sintetizar: %s", e.what());
        return nullptr;
    } catch (const std::exception& e) {
        LOGE("exceção em sintetizar: %s", e.what());
        return nullptr;
    } catch (...) {
        LOGE("exceção desconhecida em sintetizar");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeKitten_fecharSessao(
    JNIEnv*, jclass, jlong h) {
    delete reinterpret_cast<Sessao*>(h);
}
