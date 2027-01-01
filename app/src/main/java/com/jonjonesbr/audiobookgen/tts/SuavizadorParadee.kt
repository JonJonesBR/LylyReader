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
    fun aplicar(amostras: FloatArray, taxa: Int): FloatArray =
        amostras.copyOf().also { aplicarNoLugar(it, taxa) }

    /** A síntese pode reaproveitar o vetor que acabou de juntar, sem alterar as frases de origem. */
    fun aplicarNoLugar(amostras: FloatArray, taxa: Int) {
        if (amostras.isEmpty() || taxa <= 2 * CENTRO_HZ) return
        criarFiltro(taxa).aplicarNoLugar(amostras)
    }

    /** Filtro com estado persistente entre blocos (saída idêntica à filtragem do áudio concatenado). */
    fun criarFiltro(taxa: Int): Filtro = Filtro(if (taxa <= 2 * CENTRO_HZ) null else coeficientes(taxa))

    internal class Filtro(private val c: Coeficientes?) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun aplicarNoLugar(amostras: FloatArray) = aplicarNoLugar(amostras, amostras.size)

        fun aplicarNoLugar(amostras: FloatArray, quantidade: Int) {
            val coef = c ?: return
            for (i in 0 until quantidade) {
                val x = amostras[i].toDouble()
                val y = coef.b0 * x + coef.b1 * x1 + coef.b2 * x2 - coef.a1 * y1 - coef.a2 * y2
                x2 = x1
                x1 = x
                y2 = y1
                y1 = y
                amostras[i] = y.toFloat()
            }
        }
    }

    /** Coeficientes do filtro, já divididos por a0. */
    internal data class Coeficientes(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

    /** Coeficientes do sino (receita clássica de equalizador paramétrico). */
    internal fun coeficientes(taxa: Int): Coeficientes {
        val a = 10.0.pow(GANHO_DB / DECIBEIS_POR_AMPLITUDE)
        val w0 = 2 * PI * CENTRO_HZ / taxa
        val alfa = sin(w0) / (2 * Q)
        val doisCos = cos(w0) * 2
        val a0 = 1 + alfa / a
        return Coeficientes(
            b0 = (1 + alfa * a) / a0,
            b1 = -doisCos / a0,
            b2 = (1 - alfa * a) / a0,
            a1 = -doisCos / a0,
            a2 = (1 - alfa / a) / a0
        )
    }
}
