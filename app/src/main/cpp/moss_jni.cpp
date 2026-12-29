#include <jni.h>
#include <sentencepiece_processor.h>
#include <memory>
#include "moss_engine.h"
#include "moss_weights.h"

namespace {
struct Model {
    moss::Engine engine;
    sentencepiece::SentencePieceProcessor tokenizer;
    explicit Model(const std::string& dir) : engine(dir) {
        if (!tokenizer.Load(dir + "/tokenizer.model").ok())
            throw std::runtime_error("Tokenizador MOSS inválido");
    }
};

std::string bytes(JNIEnv* env, jbyteArray src) {
    std::string out(env->GetArrayLength(src), '\0');
    env->GetByteArrayRegion(src, 0, out.size(), reinterpret_cast<jbyte*>(out.data()));
    return out;
}

void fail(JNIEnv* env, const std::exception& e) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
}
}

extern "C" JNIEXPORT void JNICALL
Java_com_jonjonesbr_audiobookgen_tts_MossJni_convert(JNIEnv* env, jobject, jbyteArray dir) {
    try {
        moss::convert(bytes(env, dir));
    } catch (const std::exception& e) { fail(env, e); }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jonjonesbr_audiobookgen_tts_MossJni_open(JNIEnv* env, jobject, jbyteArray dir) {
    try {
        return reinterpret_cast<jlong>(new Model(bytes(env, dir)));
    } catch (const std::exception& e) { fail(env, e); return 0; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_jonjonesbr_audiobookgen_tts_MossJni_speak(
        JNIEnv* env, jobject, jlong handle, jbyteArray text, jint preset, jbyteArray path) {
    try {
        auto& model = *reinterpret_cast<Model*>(handle);
        moss::Codes ids;
        if (!model.tokenizer.Encode(bytes(env, text), &ids).ok())
            throw std::runtime_error("Falha no tokenizador MOSS");
        auto pcm = model.engine.speak(ids, preset, bytes(env, path));
        auto output = env->NewFloatArray(static_cast<jsize>(pcm.size()));
        if (output) env->SetFloatArrayRegion(output, 0, pcm.size(), pcm.data());
        return output;
    } catch (const std::exception& e) { fail(env, e); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_jonjonesbr_audiobookgen_tts_MossJni_close(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Model*>(handle);
}
