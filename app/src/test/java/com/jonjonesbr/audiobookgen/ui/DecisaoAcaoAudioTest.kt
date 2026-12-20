package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisaoAcaoAudioTest {

    private val inicial = SessaoAudioSnapshot(
        livroId = "livro-1",
        guidedAtiva = false,
        guidedCaminho = null,
        playerCaminho = null,
    )

    @Test
    fun retornoValidoQuandoNadaMudou() {
        assertTrue(DecisaoAcaoAudio.retornoAindaValido(3L, 3L, emPrimeiroPlano = true, inicial, inicial))
    }

    @Test
    fun ignoraTokenDesatualizado() {
        assertFalse(DecisaoAcaoAudio.retornoAindaValido(2L, 3L, emPrimeiroPlano = true, inicial, inicial))
    }

    @Test
    fun ignoraQuandoSaiuDoPrimeiroPlano() {
        assertFalse(DecisaoAcaoAudio.retornoAindaValido(1L, 1L, emPrimeiroPlano = false, inicial, inicial))
    }

    @Test
    fun ignoraRespostaAtrasadaDeOutroLivro() {
        val atual = inicial.copy(livroId = "livro-2")
        assertFalse(DecisaoAcaoAudio.retornoAindaValido(1L, 1L, emPrimeiroPlano = true, inicial, atual))
    }

    @Test
    fun ignoraQuandoOutraSessaoGuiadaIniciouDuranteEspera() {
        val atual = inicial.copy(guidedAtiva = true, guidedCaminho = "/livros/outro.epub")
        assertFalse(DecisaoAcaoAudio.retornoAindaValido(1L, 1L, emPrimeiroPlano = true, inicial, atual))
    }

    @Test
    fun ignoraQuandoOutroAudiobookIniciouDuranteEspera() {
        val atual = inicial.copy(playerCaminho = "/audios/outro.mp3")
        assertFalse(DecisaoAcaoAudio.retornoAindaValido(1L, 1L, emPrimeiroPlano = true, inicial, atual))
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
