package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliticaDownloadSilenciosoTest {

    private val tamanho = 300L * 1024L * 1024L
    private val espacoDeSobra = 2L * tamanho

    @Test
    fun iniciaQuandoWifiEEspacoSuficiente() {
        assertEquals(
            DecisaoDownloadSilencioso.INICIAR,
            PoliticaDownloadSilencioso.decidir(false, false, espacoDeSobra, tamanho)
        )
    }

    @Test
    fun deixaPendenteEmRedeTarifada() {
        assertEquals(
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(false, true, espacoDeSobra, tamanho)
        )
    }

    @Test
    fun deixaPendenteSemDoDoEspacoLivreExigido() {
        assertEquals(
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(false, false, espacoDeSobra - 1L, tamanho)
        )
    }

    @Test
    fun iniciaNoLimiteExatoDoEspacoLivre() {
        assertEquals(
            DecisaoDownloadSilencioso.INICIAR,
            PoliticaDownloadSilencioso.decidir(false, false, espacoDeSobra, tamanho)
        )
    }

    @Test
    fun limpaPendenteQuandoJaTemVozOuFila() {
        assertEquals(
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(true, false, espacoDeSobra, tamanho)
        )
    }

    @Test
    fun livroBaixandoNaoContaComoVozNaFila() {
        val estados = mapOf("livro-1" to EstadoDownload.BAIXANDO, "piper" to EstadoDownload.ERRO)
        assertFalse(PoliticaDownloadSilencioso.temVozNaFila(estados, setOf("phonon-40m", "piper")))
    }

    @Test
    fun vozNaFilaOuBaixandoConta() {
        val ids = setOf("phonon-40m", "piper")
        assertTrue(PoliticaDownloadSilencioso.temVozNaFila(mapOf("piper" to EstadoDownload.NA_FILA), ids))
        assertTrue(PoliticaDownloadSilencioso.temVozNaFila(mapOf("phonon-40m" to EstadoDownload.BAIXANDO), ids))
    }

    @Test
    fun jaTemVozGanhaDaRedeTarifada() {
        assertEquals(
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(true, true, 0L, tamanho)
        )
    }
}
