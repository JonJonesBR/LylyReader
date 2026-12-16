package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class SuavizadorParadeeTest {

    private val taxa = 24_000

    private fun seno(freq: Double, segundos: Double = 0.5) =
        FloatArray((taxa * segundos).toInt()) { i -> (0.5 * sin(2 * PI * freq * i / taxa)).toFloat() }

    /** Ganho em dB, medido depois do transitório inicial do filtro. */
    private fun ganhoDb(freq: Double): Double {
        val entrada = seno(freq)
        val saida = SuavizadorParadee.aplicar(entrada, taxa)
        val inicio = taxa / 10
        fun rms(a: FloatArray) = sqrt((inicio until a.size).sumOf { (a[it] * a[it]).toDouble() } / (a.size - inicio))
        return 20 * kotlin.math.log10(rms(saida) / rms(entrada))
    }

    @Test fun `graves e medios da voz passam quase sem mudanca`() {
        assertEquals(0.0, ganhoDb(200.0), 0.2)
        assertEquals(0.0, ganhoDb(800.0), 0.5)
    }

    @Test fun `o centro da faixa do zumbido desce 4 dB`() {
        assertEquals(SuavizadorParadee.GANHO_DB, ganhoDb(SuavizadorParadee.CENTRO_HZ), 0.3)
    }

    @Test fun `a faixa de 2 a 8 kHz sai mais baixa e o extremo agudo quase nao muda`() {
        assertTrue(ganhoDb(2_500.0) < -1.0)
        assertTrue(ganhoDb(7_000.0) < -1.0)
        assertTrue(ganhoDb(11_000.0) > -0.5)
    }

    @Test fun `audio vazio volta vazio e o original nao muda`() {
        assertEquals(0, SuavizadorParadee.aplicar(FloatArray(0), taxa).size)
        val original = seno(1_000.0, 0.01)
        val copia = original.copyOf()
        SuavizadorParadee.aplicar(original, taxa)
        assertArrayEquals(copia, original, 0f)
    }

    @Test fun `nao estoura o volume`() {
        val saida = SuavizadorParadee.aplicar(seno(4_500.0), taxa)
        assertTrue(saida.all { kotlin.math.abs(it) <= 0.5f * 10.0.pow(0.05).toFloat() })
    }
}
