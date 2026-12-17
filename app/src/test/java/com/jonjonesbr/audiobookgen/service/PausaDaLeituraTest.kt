package com.jonjonesbr.audiobookgen.service

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PausaDaLeituraTest {
    @Test
    fun retomadaLiberaSomenteALeituraAindaAtiva() = runBlocking {
        val pausa = PausaDaLeitura()
        pausa.pausar(0f) { false }
        val antiga = launch(start = CoroutineStart.UNDISPATCHED) {
            pausa.aguardarRetomada()
            error("leitura cancelada avançou")
        }
        antiga.cancel()
        val nova = launch(start = CoroutineStart.UNDISPATCHED) { pausa.aguardarRetomada() }
        assertTrue(nova.isActive)
        assertFalse(pausa.retomarPlayer())
        withTimeout(1000L) { nova.join() }
        assertFalse(nova.isCancelled)
    }

    @Test
    fun sonecaDepoisDaPausaMantemProgressoEAudio() {
        val pausa = PausaDaLeitura()
        assertTrue(pausa.pausar(0.5f) { true })
        assertFalse(pausa.pausar(0f) { error("não consultar o player parado") })
        assertEquals(0.5f, pausa.progresso)
        assertTrue(pausa.retomarPlayer())
        assertFalse(pausa.ativa)
    }

    @Test
    fun pausaDuranteSinteseNaoReiniciaTrechoAnterior() {
        val pausa = PausaDaLeitura()
        pausa.pausar(0f) { false }
        assertFalse(pausa.retomarPlayer())
        assertFalse(pausa.ativa)
    }

    @Test
    fun trocaDeCapituloLimpaPausaAnterior() {
        val pausa = PausaDaLeitura()
        pausa.pausar(1f) { false }
        pausa.limpar()
        assertNull(pausa.progresso)
        assertTrue(pausa.pausar(0f) { true })
        assertTrue(pausa.retomarPlayer())
    }
}
