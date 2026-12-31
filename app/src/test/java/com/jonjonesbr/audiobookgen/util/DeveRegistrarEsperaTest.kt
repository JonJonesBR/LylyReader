package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeveRegistrarEsperaTest {

    @Test
    fun esperaCurtaSemEstouroNaoRegistra() {
        assertFalse(deveRegistrarEspera(esperaMs = 0L, estourou = false))
        assertFalse(deveRegistrarEspera(esperaMs = 120L, estourou = false))
    }

    @Test
    fun esperaDeExatos300MsNaoRegistra() {
        assertFalse(deveRegistrarEspera(esperaMs = 300L, estourou = false))
    }

    @Test
    fun esperaAcimaDe300MsRegistra() {
        assertTrue(deveRegistrarEspera(esperaMs = 301L, estourou = false))
        assertTrue(deveRegistrarEspera(esperaMs = 2_500L, estourou = false))
    }

    @Test
    fun estouroDoTempoRegistraMesmoComEsperaCurta() {
        assertTrue(deveRegistrarEspera(esperaMs = 0L, estourou = true))
        assertTrue(deveRegistrarEspera(esperaMs = 5_000L, estourou = true))
    }
}
