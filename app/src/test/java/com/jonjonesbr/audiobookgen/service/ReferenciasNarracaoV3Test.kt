package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
