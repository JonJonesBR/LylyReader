package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MossNativeTest {
    @Test
    fun `separa na pausa e preserva todas as palavras do capitulo`() {
        val frase = "O menino caminhou devagar pela estrada para buscar o pão da manhã."
        val texto = List(15) { frase }.joinToString(" ")
        val trechos = trechosMoss(texto)
        assertTrue(trechos.all { it.endsWith('.') && it.length <= 150 })
        assertEquals(texto, trechos.joinToString(" "))
    }

    @Test
    fun `palavra longa nao perde caracteres nem divide pares substitutos`() {
        val texto = "a".repeat(149) + "🦉" + "b".repeat(300)
        val trechos = trechosMoss(texto)
        assertEquals(texto, trechos.joinToString(""))
        assertTrue(trechos.all { it.length <= 150 && !it.last().isHighSurrogate() })
        assertTrue(trechosMoss("   ").isEmpty())
    }
}
