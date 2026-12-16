package com.jonjonesbr.audiobookgen.tts

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Filtro aplicado ao áudio do Paradee logo depois da síntese, para tirar parte do zumbido metálico da voz.
 *
 * O modelo destilado do Paradee deixa um zumbido leve na fala vozeada, concentrado entre 2 e 8 kHz (os autores
 * citam isso e o removem com um filtro próprio depois da síntese, que não vem no modelo publicado). Aqui vai um
 * corte em sino, suave, centrado nessa faixa: abaixo de 1 kHz e acima de 10 kHz quase nada muda. Puro, sem Android.
 */
internal object SuavizadorParadee {
    /** Centro do corte. */
    const val CENTRO_HZ = 4_500.0
    /** Quanto o centro desce. */
    const val GANHO_DB = -4.0
    /** Largura do sino: 0,7 cobre de ~2 a ~8 kHz com metade do corte ou mais. */
    private const val Q = 0.7
    private const val DECIBEIS_POR_AMPLITUDE = 40.0

    /** Devolve [amostras] filtradas (um novo array; o original não muda). */
    fun aplicar(amostras: FloatArray, taxa: Int): FloatArray {
        if (amostras.isEmpty() || taxa <= 2 * CENTRO_HZ) return amostras.copyOf()
        val (b0, b1, b2, a1, a2) = coeficientes(taxa)
        val saida = FloatArray(amostras.size)
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        for (i in amostras.indices) {
            val x = amostras[i].toDouble()
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            saida[i] = y.toFloat()
        }
        return saida
    }

    /** Coeficientes do sino (receita clássica de equalizador paramétrico): b0, b1, b2, a1, a2, já divididos por a0. */
    internal fun coeficientes(taxa: Int): DoubleArray {
        val a = 10.0.pow(GANHO_DB / DECIBEIS_POR_AMPLITUDE)
        val w0 = 2 * PI * CENTRO_HZ / taxa
        val alfa = sin(w0) / (2 * Q)
        val cosW0 = cos(w0)
        val a0 = 1 + alfa / a
        return doubleArrayOf(
            (1 + alfa * a) / a0,
            -2 * cosW0 / a0,
            (1 - alfa * a) / a0,
            -2 * cosW0 / a0,
            (1 - alfa / a) / a0
        )
    }
}
