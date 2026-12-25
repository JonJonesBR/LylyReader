#include <jni.h>
#include <android/log.h>

#include <espeak-ng/espeak_ng.h>
#include <espeak-ng/speak_lib.h>
#include <onnxruntime_cxx_api.h>

#include <cstdint>
#include <exception>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "TinyVocaJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// espeak-ng não é thread-safe: todas as chamadas ao espeak passam por este mutex.
std::mutex gEspeakMutex;
bool gEspeakPronto = false;
std::string gEspeakDir;
std::string gEspeakVoz;

constexpr int kLimiteClausulas = 10000;

struct Sessao {
    std::unique_ptr<Ort::Session> sessao;
};

std::string paraString(JNIEnv* env, jstring texto) {
    if (!texto) return std::string();
    const char* c = env->GetStringUTFChars(texto, nullptr);
    if (!c) return std::string();
    std::string resultado(c);
    env->ReleaseStringUTFChars(texto, c);
    return resultado;
}

Ort::Env& ambienteOrt() {
    static Ort::Env ambiente(ORT_LOGGING_LEVEL_WARNING, "tinyvoca");
    return ambiente;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeTinyVoca_espeakIniciar(
    JNIEnv* env, jclass, jstring dir, jstring voz) {
    const std::string dirAtual = paraString(env, dir);
    const std::string vozAtual = paraString(env, voz);
    std::string erro;
    try {
        std::lock_guard<std::mutex> guard(gEspeakMutex);
        if (!gEspeakPronto || dirAtual != gEspeakDir || vozAtual != gEspeakVoz) {
            gEspeakPronto = false;
            espeak_ng_InitializePath(dirAtual.c_str());
            espeak_ng_ERROR_CONTEXT contexto = nullptr;
            const espeak_ng_STATUS status = espeak_ng_Initialize(&contexto);
            espeak_ng_ClearErrorContext(&contexto);
            if (status != ENS_OK) {
                erro = "espeak_ng_Initialize falhou (" + std::to_string(static_cast<int>(status)) +
                       ") com dados em " + dirAtual;
            } else if (espeak_ng_InitializeOutput(ENOUTPUT_MODE_SYNCHRONOUS, 0, nullptr) != ENS_OK) {
                erro = "espeak_ng_InitializeOutput falhou";
            } else if (espeak_SetVoiceByName(vozAtual.c_str()) != EE_OK) {
                erro = "voz do espeak inválida: " + vozAtual;
            } else {
                gEspeakPronto = true;
                gEspeakDir = dirAtual;
                gEspeakVoz = vozAtual;
            }
        }
    } catch (const std::exception& e) {
        erro = std::string("exceção no espeak: ") + e.what();
    } catch (...) {
        erro = "exceção desconhecida no espeak";
    }
    if (!erro.empty()) LOGE("%s", erro.c_str());
    return env->NewStringUTF(erro.c_str());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeTinyVoca_espeakFonemasSeparados(
    JNIEnv* env, jclass, jbyteArray texto) {
    if (!texto) return nullptr;
    const jsize tamanho = env->GetArrayLength(texto);
    std::vector<char> entrada(static_cast<std::size_t>(tamanho) + 1, '\0');
    env->GetByteArrayRegion(texto, 0, tamanho, reinterpret_cast<jbyte*>(entrada.data()));

    std::string saida;
    try {
        std::lock_guard<std::mutex> guard(gEspeakMutex);
        if (!gEspeakPronto) {
            LOGE("espeakFonemasSeparados chamado antes de espeakIniciar com sucesso");
            return nullptr;
        }
        const void* ponteiro = entrada.data();
        for (int i = 0; ponteiro != nullptr && i < kLimiteClausulas; ++i) {
            // Equivalente a `espeak-ng --ipa --sep=_` (sem tie).
            const char* clausula = espeak_TextToPhonemes(
                &ponteiro, espeakCHARS_UTF8,
                espeakPHONEMES_IPA | ('_' << 8));
            if (clausula && *clausula) {
                if (!saida.empty()) saida += ' ';
                saida += clausula;
            }
        }
    } catch (const std::exception& e) {
        LOGE("exceção em espeakFonemasSeparados: %s", e.what());
        return nullptr;
    } catch (...) {
        LOGE("exceção desconhecida em espeakFonemasSeparados");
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
Java_com_jonjonesbr_audiobookgen_tts_NativeTinyVoca_criarSessao(
    JNIEnv* env, jclass, jstring modelo, jint threads) {
    const std::string caminho = paraString(env, modelo);
    try {
        Ort::SessionOptions opcoes;
        opcoes.SetIntraOpNumThreads(threads > 0 ? threads : 1);
        opcoes.SetInterOpNumThreads(1);
        // Sem girar em falso antes de dormir: a síntese não gasta CPU que o áudio precisa.
        opcoes.AddConfigEntry("session.intra_op.allow_spinning", "0");
        opcoes.AddConfigEntry("session.inter_op.allow_spinning", "0");
        opcoes.AddConfigEntry("session.set_denormal_as_zero", "1");
        opcoes.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        // Arena ligada com encolhimento ao fim de cada Run(): mais velocidade sem reter memória ociosa.
        opcoes.EnableCpuMemArena();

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

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_NativeTinyVoca_sintetizar(
    JNIEnv* env,
    jclass,
    jlong h,
    jlongArray tokens,
    jlongArray stress,
    jint voice,
    jfloat speed,
    jfloat pitchShift,
    jfloat pitchRange) {
    auto* sessao = reinterpret_cast<Sessao*>(h);
    if (!sessao || !sessao->sessao || !tokens || !stress) return nullptr;
    const jsize nTokens = env->GetArrayLength(tokens);
    const jsize nStress = env->GetArrayLength(stress);
    if (nTokens <= 0 || nTokens != nStress) return nullptr;

    static_assert(sizeof(jlong) == sizeof(int64_t), "jlong deve ter 64 bits");
    std::vector<int64_t> tokensVec(static_cast<std::size_t>(nTokens));
    std::vector<int64_t> stressVec(static_cast<std::size_t>(nStress));
    env->GetLongArrayRegion(tokens, 0, nTokens, reinterpret_cast<jlong*>(tokensVec.data()));
    env->GetLongArrayRegion(stress, 0, nStress, reinterpret_cast<jlong*>(stressVec.data()));

    try {
        Ort::MemoryInfo memoria = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        const int64_t formaSeq[] = {1, static_cast<int64_t>(tokensVec.size())};
        const int64_t formaEscalar[] = {1};
        int64_t vozValor = voice;
        float speedValor = speed;
        float pitchShiftValor = pitchShift;
        float pitchRangeValor = pitchRange;

        const char* nomesEntrada[] = {
            "tokens", "stress", "voice", "speed", "pitch_shift", "pitch_range"
        };
        std::vector<Ort::Value> entradas;
        entradas.reserve(6);
        entradas.push_back(Ort::Value::CreateTensor<int64_t>(
            memoria, tokensVec.data(), tokensVec.size(), formaSeq, 2));
        entradas.push_back(Ort::Value::CreateTensor<int64_t>(
            memoria, stressVec.data(), stressVec.size(), formaSeq, 2));
        entradas.push_back(Ort::Value::CreateTensor<int64_t>(
            memoria, &vozValor, 1, formaEscalar, 1));
        entradas.push_back(Ort::Value::CreateTensor<float>(
            memoria, &speedValor, 1, formaEscalar, 1));
        entradas.push_back(Ort::Value::CreateTensor<float>(
            memoria, &pitchShiftValor, 1, formaEscalar, 1));
        entradas.push_back(Ort::Value::CreateTensor<float>(
            memoria, &pitchRangeValor, 1, formaEscalar, 1));

        const char* nomesSaida[] = {"audio"};
        Ort::RunOptions opcoesRun;
        opcoesRun.AddConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0");
        std::vector<Ort::Value> saidas = sessao->sessao->Run(
            opcoesRun, nomesEntrada, entradas.data(), entradas.size(), nomesSaida, 1);
        if (saidas.empty() || !saidas[0].IsTensor()) return nullptr;

        const float* dados = saidas[0].GetTensorData<float>();
        const std::size_t total = saidas[0].GetTensorTypeAndShapeInfo().GetElementCount();
        jfloatArray resultado = env->NewFloatArray(static_cast<jsize>(total));
        if (resultado && total > 0) {
            env->SetFloatArrayRegion(resultado, 0, static_cast<jsize>(total), dados);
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
Java_com_jonjonesbr_audiobookgen_tts_NativeTinyVoca_fecharSessao(
    JNIEnv*, jclass, jlong h) {
    delete reinterpret_cast<Sessao*>(h);
}
