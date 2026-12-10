package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KittenTokensTest {

    @Test fun lerVocabDecodificaCaracteresEEscapesUnicode() {
        val json = """{";": 1, "\"": 11, " ": 16, "\u0303": 17, "a": 43, "ɡ": 86}"""
        val vocab = KittenTokens.lerVocab(json)
        assertEquals(1L, vocab[';'])
        assertEquals(11L, vocab['"'])
        assertEquals(16L, vocab[' '])
        assertEquals(17L, vocab['\u0303'])
        assertEquals(43L, vocab['a'])
        assertEquals(86L, vocab['ɡ'])
    }

    @Test fun normalizarFonemasEspeakAplicaE2mEFoldEPreservacaoDePontuacao() {
        val bruto = "o_l-a^ɪ d^ʒi gɐ\u0303"
        val normalizado = KittenTokens.normalizarFonemasEspeak(bruto, "Olá!")
        assertEquals("o_lI ʤi ɡɐ̃!", normalizado)
    }

    @Test fun tokenizarColocaMolduraEIgnoraDesconhecidos() {
        val vocab = mapOf('a' to 43L, 'b' to 44L)
        val ids = KittenTokens.tokenizar("ab?", vocab)
        assertArrayEquals(longArrayOf(0L, 43L, 44L, 10L, 0L), ids)
        assertNull(KittenTokens.tokenizar("", vocab))
        assertNull(KittenTokens.tokenizar("???", vocab))
    }

    @Test fun indiceEstiloRespeitaLimitesDoPack() {
        assertEquals(0, KittenTokens.indiceEstilo(0, 510))
        assertEquals(49, KittenTokens.indiceEstilo(50, 510))
        assertEquals(509, KittenTokens.indiceEstilo(900, 510))
        assertEquals(0, KittenTokens.indiceEstilo(10, 0))
    }
}
