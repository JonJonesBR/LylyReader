package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro

/** Fotografia da sessão de áudio no momento em que o usuário acionou a consulta assíncrona. */
internal data class SessaoAudioSnapshot(
    val livroId: String,
    val guidedAtiva: Boolean,
    val guidedCaminho: String?,
    val playerCaminho: String?,
)

/** Ação a executar após a resolução assíncrona do audiobook vinculado e revalidação do estado atual. */
internal enum class AcaoAposResolucaoAudio {
    ALTERNAR_PLAY_PAUSE_PLAYER,
    INICIAR_AUDIOBOOK,
    ABRIR_GUIADA,
    OFERECER_ACESSO_INDISPONIVEL,
    OFERECER_AUSENTE,
}

/** Regras puras para validar retornos atrasados e decidir a ação sem iniciar síntese online silenciosamente. */
internal object DecisaoAcaoAudio {

    fun retornoAindaValido(
        tokenSolicitado: Long,
        tokenAtual: Long,
        emPrimeiroPlano: Boolean,
        livroIdAtual: String?,
        snapshotInicial: SessaoAudioSnapshot,
        guidedAtivaAgora: Boolean,
        guidedCaminhoAgora: String?,
        playerCaminhoAgora: String?,
    ): Boolean {
        if (tokenSolicitado != tokenAtual) return false
        if (!emPrimeiroPlano) return false
        if (livroIdAtual != snapshotInicial.livroId) return false
        if (guidedAtivaAgora && (!snapshotInicial.guidedAtiva || guidedCaminhoAgora != snapshotInicial.guidedCaminho)) {
            return false
        }
        if (playerCaminhoAgora != null && playerCaminhoAgora != snapshotInicial.playerCaminho) {
            return false
        }
        return true
    }

    fun decidirAcao(
        estado: EstadoAudioDoLivro,
        playerCaminhoAgora: String?,
        permitirTogglePlayer: Boolean,
    ): AcaoAposResolucaoAudio = when (estado) {
        is EstadoAudioDoLivro.Disponivel -> {
            if (permitirTogglePlayer && playerCaminhoAgora == estado.caminho) {
                AcaoAposResolucaoAudio.ALTERNAR_PLAY_PAUSE_PLAYER
            } else {
                AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK
            }
        }
        EstadoAudioDoLivro.SemVinculo -> AcaoAposResolucaoAudio.ABRIR_GUIADA
        is EstadoAudioDoLivro.AcessoIndisponivel -> AcaoAposResolucaoAudio.OFERECER_ACESSO_INDISPONIVEL
        is EstadoAudioDoLivro.Ausente -> AcaoAposResolucaoAudio.OFERECER_AUSENTE
    }
}
