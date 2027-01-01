package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.Comparacao
import com.jonjonesbr.audiobookgen.domain.PedidoDeAmostra
import com.jonjonesbr.audiobookgen.domain.SuporteDoRitmo
import com.jonjonesbr.audiobookgen.domain.pedidoDaAmostra
import com.jonjonesbr.audiobookgen.domain.suporteDoRitmo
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

    @Test
    fun selecaoVenceOVisivelQueVenceOCache() {
        assertEquals("marcado", trechoInicialDaComparacao(" marcado ", { "visível" }, "cache"))
        assertEquals("visível", trechoInicialDaComparacao(null, { "visível" }, "cache"))
        assertEquals("cache", trechoInicialDaComparacao("  ", { null }, "cache"))
        assertEquals("", trechoInicialDaComparacao(null, { null }, null))
    }

    @Test
    fun corteNaoParteEmojiNemAcentoCombinado() {
        val base = "a".repeat(298)
        // Par substituto, acento combinado, emoji com juntador, tom de pele e bandeira caindo no limite.
        val inteiros = listOf(
            "\uD83D\uDE00",
            "e\u0301",
            "\uD83D\uDC69\u200D\uD83D\uDCBB",
            "\uD83D\uDC4D\uD83C\uDFFD",
            "\uD83C\uDDE7\uD83C\uDDF7",
        )
        inteiros.forEach { assertEquals("$base…", trechoParaComparar(base + it + "fim")) }
    }

    @Test
    fun selecaoDe301CaracteresCabeEm300() {
        val cortado = trechoParaComparar("a".repeat(299) + "\uD83D\uDE00")
        assertEquals("a".repeat(299) + "…", cortado)
    }

    @Test
    fun doisMotoresRecebemOMesmoPedidoDaComparacao() {
        val comparacao = Comparacao("marcado", 120)
        val falado = mutableMapOf<String, PedidoDeAmostra>()
        listOf("motorA", "motorB").forEach { motor ->
            falado[motor] = pedidoDaAmostra(comparacao, ritmoGlobal = 80) { "padrão de $motor" }
        }
        assertEquals(PedidoDeAmostra("marcado", 120, comparar = true), falado["motorA"])
        assertEquals(falado["motorA"], falado["motorB"])
    }

    @Test
    fun foraDaComparacaoValemORitmoGlobalEOTextoPadrao() {
        assertEquals(PedidoDeAmostra("padrão", 80, comparar = false), pedidoDaAmostra(null, 80) { "padrão" })
    }

    @Test
    fun comparacaoComecaEmCemPorCento() {
        assertEquals(100, Comparacao("x").ritmo)
    }

    @Test
    fun avisaQuandoOMotorNaoSegueORitmo() {
        listOf("pocket", "phonon", "zonos", "pokka", "gemini", "openrouter").forEach {
            assertEquals(SuporteDoRitmo.SEM_AJUSTE, suporteDoRitmo(it, 120))
            assertEquals(SuporteDoRitmo.COMPLETO, suporteDoRitmo(it, 100))
        }
        listOf("android", "onnx", "kokoro", "edge").forEach {
            assertEquals(SuporteDoRitmo.COMPLETO, suporteDoRitmo(it, 200))
        }
        assertEquals(SuporteDoRitmo.COMPLETO, suporteDoRitmo("elevenlabs", 120))
        assertEquals(SuporteDoRitmo.LIMITADO, suporteDoRitmo("elevenlabs", 121))
        assertEquals(SuporteDoRitmo.LIMITADO, suporteDoRitmo("elevenlabs", 50))
    }
}
