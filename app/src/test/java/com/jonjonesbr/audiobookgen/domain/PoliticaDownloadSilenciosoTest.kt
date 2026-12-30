package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliticaDownloadSilenciosoTest {

    private val tamanho = 300L * 1024L * 1024L
    private val espacoDeSobra = 2L * tamanho

    /** Decisão sem voz pronta, sem fila e sem falha anterior: o caso do primeiro acesso. */
    private fun decidirPrimeiroAcesso(redeTarifada: Boolean, espacoLivre: Long = espacoDeSobra) =
        PoliticaDownloadSilencioso.decidir(
            temVozPronta = false,
            vozNaFilaOuFalhou = false,
            redeTarifada = redeTarifada,
            espacoLivreBytes = espacoLivre,
            tamanhoBytes = tamanho
        )

    @Test
    fun iniciaQuandoWifiEEspacoSuficiente() {
        assertEquals(DecisaoDownloadSilencioso.INICIAR, decidirPrimeiroAcesso(redeTarifada = false))
    }

    @Test
    fun deixaPendenteEmRedeTarifada() {
        assertEquals(DecisaoDownloadSilencioso.DEIXAR_PENDENTE, decidirPrimeiroAcesso(redeTarifada = true))
    }

    @Test
    fun deixaPendenteSemDoDoEspacoLivreExigido() {
        assertEquals(
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE,
            decidirPrimeiroAcesso(redeTarifada = false, espacoLivre = espacoDeSobra - 1L)
        )
    }

    @Test
    fun iniciaNoLimiteExatoDoEspacoLivre() {
        assertEquals(
            DecisaoDownloadSilencioso.INICIAR,
            decidirPrimeiroAcesso(redeTarifada = false, espacoLivre = espacoDeSobra)
        )
    }

    @Test
    fun limpaPendenteQuandoJaTemVozPronta() {
        assertEquals(
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(
                temVozPronta = true,
                vozNaFilaOuFalhou = false,
                redeTarifada = false,
                espacoLivreBytes = espacoDeSobra,
                tamanhoBytes = tamanho
            )
        )
    }

    @Test
    fun vozProntaGanhaDaRedeTarifadaEDeVozNaFila() {
        assertEquals(
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(
                temVozPronta = true,
                vozNaFilaOuFalhou = true,
                redeTarifada = true,
                espacoLivreBytes = 0L,
                tamanhoBytes = tamanho
            )
        )
    }

    @Test
    fun vozNaFilaOuFalhaDeixaPendenteMesmoComWifi() {
        assertEquals(
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE,
            PoliticaDownloadSilencioso.decidir(
                temVozPronta = false,
                vozNaFilaOuFalhou = true,
                redeTarifada = false,
                espacoLivreBytes = espacoDeSobra,
                tamanhoBytes = tamanho
            )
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
}
