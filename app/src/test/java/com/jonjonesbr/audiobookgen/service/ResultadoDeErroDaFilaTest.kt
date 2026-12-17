package com.jonjonesbr.audiobookgen.service

import androidx.work.ListenableWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Um item da fila que falha depois de enfileirar o próximo não pode devolver Result.failure:
 * o próximo foi encadeado com APPEND_OR_REPLACE e o WorkManager o falharia junto,
 * deixando-o parado em "processando".
 */
class ResultadoDeErroDaFilaTest {

    @Test
    fun `sem proximo na fila o erro continua sendo falha`() {
        val resultado = ConversionWorker.resultadoDeErro("Falhou", "token-1", proximoNaFila = false)
        assertTrue(resultado is ListenableWorker.Result.Failure)
        val saida = (resultado as ListenableWorker.Result.Failure).outputData
        assertEquals("Falhou", saida.getString(ConversionWorker.KEY_ERROR_MSG))
        assertEquals("token-1", saida.getString(ConversionWorker.KEY_RUN_TOKEN))
    }

    @Test
    fun `com proximo na fila o erro vira sucesso marcado para nao falhar o proximo`() {
        val resultado = ConversionWorker.resultadoDeErro("Falhou", "token-1", proximoNaFila = true)
        assertTrue(resultado is ListenableWorker.Result.Success)
        val saida = (resultado as ListenableWorker.Result.Success).outputData
        assertTrue(saida.getBoolean(ConversionWorker.KEY_RESULT_ERRO, false))
        assertEquals("Falhou", saida.getString(ConversionWorker.KEY_ERROR_MSG))
        assertEquals("token-1", saida.getString(ConversionWorker.KEY_RUN_TOKEN))
    }
}
