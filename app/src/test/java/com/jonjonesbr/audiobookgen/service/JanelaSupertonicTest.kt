package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.util.OracaoGuia
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JanelaSupertonicTest {
    private fun frases(tamanho: Int) = List(6) { OracaoGuia("a".repeat(tamanho), it * tamanho) }

    @Test fun reservaAcompanhaDuracaoERitmo() {
        assertEquals(2, JanelaSupertonic.profundidade(frases(90), 0, 1f))
        assertEquals(3, JanelaSupertonic.profundidade(frases(50), 0, 1f))
        assertEquals(4, JanelaSupertonic.profundidade(frases(50), 0, 1.5f))
        assertEquals(4, JanelaSupertonic.profundidade(frases(10), 0, 1f))
    }

    @Test fun antecipaViradaQuandoUltimaOracaoEntraNaJanela() {
        assertEquals(1, JanelaSupertonic.gatilhoDoProximo(frases(10), 1f))
        assertEquals(2, JanelaSupertonic.gatilhoDoProximo(frases(50), 1f))
        assertEquals(1, JanelaSupertonic.gatilhoDoProximo(frases(50), 1.5f))
        assertEquals(3, JanelaSupertonic.gatilhoDoProximo(frases(90), 1f))
        assertEquals(0, JanelaSupertonic.gatilhoDoProximo(frases(10).take(2), 1f))
    }

    @Test fun nuncaAdiantaParagrafoAntesDaFilaAtualMesmoComTamanhosMistos() {
        val oracoes = listOf(10, 15, 80, 90, 20, 12).map { OracaoGuia("a".repeat(it), 0) }
        val gatilho = JanelaSupertonic.gatilhoDoProximo(oracoes, 1f)
        assertEquals(2, gatilho)
        assertEquals(oracoes.lastIndex, gatilho + JanelaSupertonic.profundidade(oracoes, gatilho, 1f))
    }

    @Test fun aguardaInclusiveUmaNovaTentativaSemAtrasoDeConsulta() = runTest {
        val primeira = Job()
        val segunda = Job()
        val fila = mutableMapOf(1 to primeira)
        val espera = launch(start = CoroutineStart.UNDISPATCHED) { aguardarFilaDeOracoes(fila) }
        assertTrue(espera.isActive)
        fila[2] = segunda
        primeira.complete()
        yield()
        assertTrue(espera.isActive)
        segunda.complete()
        yield()
        assertTrue(espera.isCompleted)
    }

    @Test fun cancelarAntecipacaoNaoCancelaOracaoAtual() = runTest {
        val atual = Job()
        var antecipou = false
        val espera = launch(start = CoroutineStart.UNDISPATCHED) {
            aguardarFilaDeOracoes(mapOf(1 to atual))
            antecipou = true
        }
        espera.cancelAndJoin()
        assertTrue(atual.isActive)
        atual.complete()
        assertFalse(antecipou)
    }

    @Test fun respeitaFimDoParagrafo() {
        assertEquals(1, JanelaSupertonic.profundidade(frases(10), 4, 1f))
        assertEquals(0, JanelaSupertonic.profundidade(frases(10), 5, 1f))
    }
}
