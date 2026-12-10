// A assinatura espelha as 6 entradas do modelo ONNX (a ponte JNI fica 1:1 com ele).
@file:Suppress("LongParameterList")

package com.jonjonesbr.audiobookgen.tts

/**
 * Ponte JNI do Tiny-Voca PT-BR (`tinyvoca_jni`): fonemização com espeak-ng 1.52.0 (separador `_`)
 * e sessão ONNX Runtime sobre `libonnxruntime_supertonic.so`.
 */
internal object NativeTinyVoca {
    init {
        System.loadLibrary("onnxruntime_supertonic")
        System.loadLibrary("tinyvoca_jni")
    }

    /** Inicializa o espeak-ng com os dados em [dir] e a voz [voz] (ex.: "pt-br"). "" = sucesso. */
    @JvmStatic
    external fun espeakIniciar(dir: String, voz: String): String

    /** Converte [texto] UTF-8 em fonemas IPA separados por `_` entre fones e espaço entre palavras. */
    @JvmStatic
    external fun espeakFonemasSeparados(texto: ByteArray): ByteArray?

    /** Cria uma sessão ONNX do modelo em [modelo] com [threads] threads, ou retorna 0 em falha. */
    @JvmStatic
    external fun criarSessao(modelo: String, threads: Int): Long

    /** Sintetiza áudio mono 24 kHz a partir de [tokens] e [stress] (mesmo tamanho). */
    @JvmStatic
    external fun sintetizar(
        h: Long,
        tokens: LongArray,
        stress: LongArray,
        voice: Int,
        speed: Float,
        pitchShift: Float = 0f,
        pitchRange: Float = 1f
    ): FloatArray?

    /** Libera a sessão criada por [criarSessao]. Handle 0 é ignorado. */
    @JvmStatic
    external fun fecharSessao(h: Long)
}
