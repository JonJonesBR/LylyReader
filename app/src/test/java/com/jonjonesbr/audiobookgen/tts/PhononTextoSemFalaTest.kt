package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhononTextoSemFalaTest {

    @Test
    fun `texto so com simbolos e espacos nao tem fala`() {
        assertTrue(textoSemFala("***"))
        assertTrue(textoSemFala("  -- ... "))
        assertTrue(textoSemFala(""))
    }

    @Test
    fun `texto com letra ou digito tem fala`() {
        assertFalse(textoSemFala("***Capítulo"))
        assertFalse(textoSemFala("3"))
        assertFalse(textoSemFala("ç"))
    }
}
