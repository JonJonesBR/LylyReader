package com.jonjonesbr.audiobookgen.domain

/**
 * "Variação da entonação" das vozes VITS (Piper e os pacotes importados dessa arquitetura). O modelo sorteia um
 * pouco da melodia ([ruido], noise_scale) e da duração das sílabas ([ruidoDuracao], noise_scale_w); com os
 * valores de fábrica do sherpa-onnx a fala sai correta, mas plana. Os níveis acima soltam essa variação.
 */
data class EscalasVits(val ruido: Float, val ruidoDuracao: Float)

object VariacaoVits {
    const val PADRAO = 0
    const val VIVA = 1
    const val BEM_VIVA = 2
    const val MAX = BEM_VIVA

    /** Valores documentados do sherpa-onnx (os mesmos de antes desta opção). */
    private val ESCALAS_PADRAO = EscalasVits(ruido = 0.667f, ruidoDuracao = 0.8f)
    private val ESCALAS_VIVA = EscalasVits(ruido = 0.8f, ruidoDuracao = 0.9f)
    /** Acima disto as vozes começam a soltar chiados e sílabas arrastadas. */
    private val ESCALAS_BEM_VIVA = EscalasVits(ruido = 0.95f, ruidoDuracao = 1.0f)

    fun escalas(nivel: Int): EscalasVits = when (nivel) {
        VIVA -> ESCALAS_VIVA
        BEM_VIVA -> ESCALAS_BEM_VIVA
        else -> ESCALAS_PADRAO
    }

    /** Sufixo do cache: o nível padrão mantém o áudio já guardado; os outros não se misturam com ele. */
    fun sufixoCache(nivel: Int): String = if (nivel in VIVA..MAX) "-var$nivel" else ""
}
