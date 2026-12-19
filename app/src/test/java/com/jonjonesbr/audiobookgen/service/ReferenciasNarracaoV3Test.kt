package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.NarracaoV3
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.tts.PortuguesV3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReferenciasNarracaoV3Test {
    @Test fun descontoNaoContaPausaNaturalNemInterrupcaoDoUsuario() {
        val anterior = IntervaloDeNarracao(20_000_000L, 2L, 300)
        assertEquals(450L, anterior.medirMs(470_000_000L, 2L))
        assertEquals(150L, anterior.excessoMs(450L))
        assertEquals(0L, anterior.excessoMs(299L))
        assertNull(anterior.medirMs(470_000_000L, 3L))
        assertNull(anterior.medirMs(10_000_000L, 2L))
    }

    @Test fun perguntaEmDialogoMantemPausaAntesDasAspas() {
        val pergunta = "— A gente ainda chega à cidade antes da noite?"
        assertEquals(
            PausasNaturais.aposTrecho(pergunta, aleatorio = Random(7)),
            PausasNaturais.aposTrecho("“$pergunta”", aleatorio = Random(7))
        )
    }

    @Test fun destaquesSeguemOTextoOriginalNosCortesDoSupertonic() {
        val referencias = listOf(
            "Naquela tarde a gente atravessou a ponte antiga e ouviu o primeiro sino da cidade antes de anoitecer.",
            "— A gente ainda chega à cidade antes da noite? — perguntou a menina na frente da estação.",
            "O sensor registra a temperatura a cada dez segundos e envia a média das medições para o painel.",
            "Nos termos do artigo quinto, o prazo para apresentação de recurso começa no primeiro dia útil."
        )
        for (texto in referencias) {
            val partes = PortuguesV3.dividir(texto, NarracaoV3(contexto = NarracaoV3.CONTEXTO_MIN))
            assertTrue(texto, partes.size > 1)
            var fim = 0
            for (parte in partes) {
                assertTrue(texto, parte.charsAcumulados >= fim)
                assertTrue(texto, texto.substring(fim, parte.charsAcumulados).isBlank())
                assertTrue(texto, texto.startsWith(parte.texto, parte.charsAcumulados))
                fim = parte.charsAcumulados + parte.texto.length
            }
            assertEquals(texto.length, fim)
        }
    }
}
