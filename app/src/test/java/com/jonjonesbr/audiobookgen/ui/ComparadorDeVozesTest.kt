package com.jonjonesbr.audiobookgen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComparadorDeVozesTest {
    @Test
    fun ignoraVazioEPreservaTrechoPersonalizado() {
        assertNull(trechoParaComparar(null))
        assertNull(trechoParaComparar("   "))
        assertEquals("Olá, Ana!", trechoParaComparar("  Olá, Ana! "))
    }

    @Test
    fun usaFraseCompletaAoLimitarAmostraDoLivro() {
        assertEquals("Primeira frase.", trechoParaComparar("Primeira frase. " + "texto ".repeat(80)))
    }
}
