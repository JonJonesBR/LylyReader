package com.jonjonesbr.audiobookgen.tts

/**
 * Ponte JNI do KittenTTS 2 (`libkitten_jni.so`), reusando `libonnxruntime_supertonic.so` (1.26.0)
 * e o `espeak-ng` 1.52.0 já compilados no projeto.
 */
internal object NativeKitten {
    init {
        System.loadLibrary("onnxruntime_supertonic")
        System.loadLibrary("kitten_jni")
    }

    external fun espeakIniciar(caminhoDados: String, voz: String): String

    external fun espeakFonemas(textoUtf8: ByteArray): ByteArray?

    external fun criarSessao(caminhoModelo: String, threads: Int): Long

    external fun criarSessaoOpcoes(
        caminhoModelo: String,
        threads: Int,
        usarXnnpack: Boolean,
        usarArena: Boolean,
    ): Long

    external fun sintetizar(
        handle: Long,
        ids: LongArray,
        style: FloatArray,
        speed: Float,
        manterInicio: Boolean,
    ): FloatArray?

    external fun fecharSessao(handle: Long)
}
