#include <jni.h>

#ifndef __aarch64__
// O motor só existe para arm64-v8a; nos outros (o emulador) a biblioteca apenas avisa que não há suporte.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_supported(JNIEnv *, jobject) { return JNI_FALSE; }
#else

#include "zonos_motor.h"
#include "zonos_pesos.h"

#include <android/log.h>
#include <asm/hwcap.h>
#include <sys/auxv.h>

#include <stdexcept>
#include <string>
#include <vector>

namespace {

std::string bytes(JNIEnv * env, jbyteArray origem) {
    std::string s((size_t) env->GetArrayLength(origem), '\0');
    env->GetByteArrayRegion(origem, 0, (jsize) s.size(), reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

void falhou(JNIEnv * env, const std::exception & e) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
}

// Os avisos do ggml (que por padrão vão para o stderr) explicam um encerramento do processo.
void registrar(ggml_log_level nivel, const char * texto, void *) {
    if (nivel >= GGML_LOG_LEVEL_WARN && nivel != GGML_LOG_LEVEL_CONT)
        __android_log_write(nivel == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, "ZONOS3", texto);
}

}  // namespace

// As rotinas do ggml são compiladas para ARMv8.2 com dotprod e fp16; sem elas o processo morreria na primeira conta.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_supported(JNIEnv *, jobject) {
    constexpr unsigned long PRECISA = HWCAP_ASIMDDP | HWCAP_ASIMDHP;
    return (getauxval(AT_HWCAP) & PRECISA) == PRECISA;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_convert(JNIEnv * env, jobject, jbyteArray origem, jbyteArray destino) {
    try {
        zonos::converter(bytes(env, origem), bytes(env, destino));
    } catch (const std::exception & e) { falhou(env, e); }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_open(
        JNIEnv * env, jobject, jbyteArray linguagem, jbyteArray decodificador, jint linhas) {
    try {
        ggml_log_set(registrar, nullptr);
        return reinterpret_cast<jlong>(new zonos::Motor(bytes(env, linguagem), bytes(env, decodificador), linhas));
    } catch (const std::exception & e) { falhou(env, e); return 0; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_speak(
        JNIEnv * env, jobject, jlong motor, jbyteArray texto, jbyteArray idioma, jfloatArray voz, jint semente) {
    try {
        std::vector<float> v((size_t) env->GetArrayLength(voz));
        env->GetFloatArrayRegion(voz, 0, (jsize) v.size(), v.data());
        const auto audio = reinterpret_cast<zonos::Motor *>(motor)->falar(
            bytes(env, texto), bytes(env, idioma), v, (uint32_t) semente);
        const jfloatArray saida = env->NewFloatArray((jsize) audio.size());
        if (saida) env->SetFloatArrayRegion(saida, 0, (jsize) audio.size(), audio.data());
        return saida;
    } catch (const std::exception & e) { falhou(env, e); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_jonjonesbr_audiobookgen_tts_ZonosJni_close(JNIEnv *, jobject, jlong motor) {
    delete reinterpret_cast<zonos::Motor *>(motor);
}
#endif
