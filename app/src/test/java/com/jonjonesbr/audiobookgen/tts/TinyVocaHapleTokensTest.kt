package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.tts.TinyVocaHapleTokens.Peca
import com.jonjonesbr.audiobookgen.tts.TinyVocaHapleTokens.PecaTokenizacao
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyVocaHapleTokensTest {

    @Test
    fun vocabularioTem68SimbolosEIdsEspeciais() {
        assertEquals(68, TinyVocaHapleTokens.SYMBOLS.size)
        assertEquals(0L, TinyVocaHapleTokens.ID_PAD)
        assertEquals(1L, TinyVocaHapleTokens.ID_BOS)
        assertEquals(2L, TinyVocaHapleTokens.ID_EOS)
        assertEquals(3L, TinyVocaHapleTokens.ID_SP)
        assertEquals(4L, TinyVocaHapleTokens.ID_UNK)
        assertEquals(0L, TinyVocaHapleTokens.SYMBOL_TO_ID["<pad>"])
        assertEquals(4L, TinyVocaHapleTokens.SYMBOL_TO_ID["<unk>"])
    }

    @Test
    fun normalizarPontuacaoPadronizaAspasTravessaoEReticencias() {
        val entrada = "“Olá” — disse...   tudo  [bem]?"
        val esperado = "\"Olá\" — disse… tudo (bem)?"
        assertEquals(esperado, TinyVocaHapleTokens.normalizarPontuacao(entrada))
    }

    @Test
    fun fatiarPreservaAbreviacoesDecimaisEHoras() {
        val pecas = TinyVocaHapleTokens.fatiar("Dr. João chegou às 14:30 com R$ 10,50!")
        assertEquals(
            listOf(
                Peca.Texto("Dr. João chegou às 14:30 com R$ 10,50"),
                Peca.Pontuacao("!")
            ),
            pecas
        )
    }

    @Test
    fun parseEspeakExtraiStressERemoveTagDeIdioma() {
        val palavras = TinyVocaHapleTokens.parseEspeak("(en) b_ˈo_m d_ˌi_a")
        assertEquals(2, palavras.size)
        assertEquals(listOf("b" to 0, "o" to 1, "m" to 0), palavras[0])
        assertEquals(listOf("d" to 0, "i" to 2, "a" to 0), palavras[1])
    }

    @Test
    fun tokenizarExpandeFallbackEColapsaPontuacao() {
        val seq = TinyVocaHapleTokens.tokenizar(
            listOf(
                PecaTokenizacao.Palavras(listOf(listOf("ts" to 1, "a" to 0))),
                PecaTokenizacao.Pontuacao("!"),
                PecaTokenizacao.Pontuacao("!")
            )
        )
        assertNotNull(seq)
        seq!!
        // <bos>, t, s, a, !, <eos>
        assertEquals(6, seq.ids.size)
        assertEquals(TinyVocaHapleTokens.ID_BOS, seq.ids.first())
        assertEquals(TinyVocaHapleTokens.ID_EOS, seq.ids.last())
        assertArrayEquals(longArrayOf(0, 1, 0, 0, 0, 0), seq.stress)
        assertTrue(seq.unknown.isEmpty())
    }

    @Test
    fun tokenizarSemFalaRetornaNull() {
        val seq = TinyVocaHapleTokens.tokenizar(
            listOf(PecaTokenizacao.Pontuacao("…"))
        )
        assertNull(seq)
    }
}
