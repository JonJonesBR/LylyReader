package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricoDeTrechosTest {
    private val historico = HistoricoDeTrechos()
    private val inicio = PosicaoDoTrecho(5, -72)
    private val meio = PosicaoDoTrecho(5, -350)

    @Test
    fun resultadosDaMesmaBuscaVoltamDiretoParaALinhaOriginal() {
        historico.guardar(inicio, busca = true)
        historico.guardar(meio, busca = true)
        assertTrue(historico.temAnterior)
        assertEquals(inicio, historico.voltar())
        assertFalse(historico.temAnterior)
    }

    @Test
    fun novaConsultaEOutrosSaltosGuardamOrigensDistintasSemRepetir() {
        historico.guardar(inicio, busca = true)
        historico.encerrarBusca()
        historico.guardar(meio, busca = true)
        historico.guardar(meio, busca = false)
        historico.guardar(inicio, busca = false)
        assertEquals(inicio, historico.voltar())
        assertEquals(meio, historico.voltar())
        assertEquals(inicio, historico.voltar())
        assertNull(historico.voltar())
    }
}
