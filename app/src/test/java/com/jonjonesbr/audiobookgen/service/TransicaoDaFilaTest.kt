package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.ERRO_FILA_INTERROMPIDA
import com.jonjonesbr.audiobookgen.data.QueueItem
import com.jonjonesbr.audiobookgen.data.QueueStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransicaoDaFilaTest {
    private val parametros = ParametrosConversao(
        "b.txt", "voz", "0%", "padrao", "b.mp3", "piper", runToken = "novo", filaItemId = "b"
    )

    @Test
    fun recuperaAntesEDepoisDeSalvarSemAvancarDuasVezes() {
        val a = QueueItem("a", "a", "a.txt", QueueStatus.ERRO, ERRO_FILA_INTERROMPIDA)
        val b = QueueItem("b", "b", "b.txt")
        val c = QueueItem("c", "c", "c.txt")
        val itens = mutableListOf(a, b, c)
        assertTrue(TransicaoDaFila.reconciliar(itens, "a", null, parametros))
        assertEquals(listOf(b, c), itens)
        b.status = QueueStatus.ERRO
        b.erro = ERRO_FILA_INTERROMPIDA
        b.runToken = null
        repeat(2) { assertTrue(TransicaoDaFila.reconciliar(itens, "a", null, parametros)) }
        assertEquals("novo", b.runToken)
        assertEquals(QueueStatus.PROCESSANDO, b.status)
        assertEquals(QueueStatus.PENDENTE, c.status)
    }

    @Test
    fun naoReativaItemRemovidoPausadoOuDeOutraExecucao() {
        val b = QueueItem("b", "b", "b.txt", QueueStatus.PAUSADO)
        val itens = mutableListOf(b)
        assertFalse(TransicaoDaFila.reconciliar(itens, "a", null, parametros))
        b.status = QueueStatus.PROCESSANDO
        b.runToken = "outro"
        assertFalse(TransicaoDaFila.reconciliar(itens, "a", null, parametros))
        itens.clear()
        assertFalse(TransicaoDaFila.reconciliar(itens, "a", null, parametros))
    }
}
