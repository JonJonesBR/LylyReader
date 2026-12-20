package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisaoAcaoAudioTest {

    private val snapshotBase = SessaoAudioSnapshot(
        livroId = "livro-1",
        guidedAtiva = false,
        guidedCaminho = null,
        playerCaminho = null,
    )

    @Test
    fun retornoValidoQuandoNadaMudou() {
        assertTrue(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 3L,
                tokenAtual = 3L,
                emPrimeiroPlano = true,
                livroIdAtual = "livro-1",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = false,
                guidedCaminhoAgora = null,
                playerCaminhoAgora = null,
            )
        )
    }

    @Test
    fun ignoraTokenDesatualizado() {
        assertFalse(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 2L,
                tokenAtual = 3L,
                emPrimeiroPlano = true,
                livroIdAtual = "livro-1",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = false,
                guidedCaminhoAgora = null,
                playerCaminhoAgora = null,
            )
        )
    }

    @Test
    fun ignoraQuandoSaiuDoPrimeiroPlano() {
        assertFalse(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 1L,
                tokenAtual = 1L,
                emPrimeiroPlano = false,
                livroIdAtual = "livro-1",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = false,
                guidedCaminhoAgora = null,
                playerCaminhoAgora = null,
            )
        )
    }

    @Test
    fun ignoraRespostaAtrasadaDeOutroLivro() {
        assertFalse(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 1L,
                tokenAtual = 1L,
                emPrimeiroPlano = true,
                livroIdAtual = "livro-2",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = false,
                guidedCaminhoAgora = null,
                playerCaminhoAgora = null,
            )
        )
    }

    @Test
    fun ignoraQuandoOutraSessaoGuiadaIniciouDuranteEspera() {
        assertFalse(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 1L,
                tokenAtual = 1L,
                emPrimeiroPlano = true,
                livroIdAtual = "livro-1",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = true,
                guidedCaminhoAgora = "/livros/outro.epub",
                playerCaminhoAgora = null,
            )
        )
    }

    @Test
    fun ignoraQuandoOutroAudiobookIniciouDuranteEspera() {
        assertFalse(
            DecisaoAcaoAudio.retornoAindaValido(
                tokenSolicitado = 1L,
                tokenAtual = 1L,
                emPrimeiroPlano = true,
                livroIdAtual = "livro-1",
                snapshotInicial = snapshotBase,
                guidedAtivaAgora = false,
                guidedCaminhoAgora = null,
                playerCaminhoAgora = "/audios/outro.mp3",
            )
        )
    }

    @Test
    fun decideToggleQuandoPlayerJaCarregaMesmoAudiobook() {
        val acao = DecisaoAcaoAudio.decidirAcao(
            estado = EstadoAudioDoLivro.Disponivel("/audios/a.mp3"),
            playerCaminhoAgora = "/audios/a.mp3",
            permitirTogglePlayer = true,
        )
        assertEquals(AcaoAposResolucaoAudio.ALTERNAR_PLAY_PAUSE_PLAYER, acao)
    }

    @Test
    fun decideIniciarQuandoPlayerEstaEmOutroOuToggleDesabilitado() {
        val disponivel = EstadoAudioDoLivro.Disponivel("/audios/a.mp3")
        assertEquals(
            AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK,
            DecisaoAcaoAudio.decidirAcao(disponivel, "/audios/b.mp3", permitirTogglePlayer = true)
        )
        assertEquals(
            AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK,
            DecisaoAcaoAudio.decidirAcao(disponivel, "/audios/a.mp3", permitirTogglePlayer = false)
        )
    }

    @Test
    fun decideGuiadaApenasSemVinculoENuncaSilenciosamenteEmErro() {
        assertEquals(
            AcaoAposResolucaoAudio.ABRIR_GUIADA,
            DecisaoAcaoAudio.decidirAcao(EstadoAudioDoLivro.SemVinculo, null, permitirTogglePlayer = true)
        )
        assertEquals(
            AcaoAposResolucaoAudio.OFERECER_ACESSO_INDISPONIVEL,
            DecisaoAcaoAudio.decidirAcao(
                EstadoAudioDoLivro.AcessoIndisponivel("content://x/a.mp3"),
                null,
                permitirTogglePlayer = true,
            )
        )
        assertEquals(
            AcaoAposResolucaoAudio.OFERECER_AUSENTE,
            DecisaoAcaoAudio.decidirAcao(
                EstadoAudioDoLivro.Ausente("/audios/sumiu.mp3"),
                null,
                permitirTogglePlayer = true,
            )
        )
    }
}
