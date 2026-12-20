package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedReadingManager
import com.jonjonesbr.audiobookgen.service.PlayerNotificationManager
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Fotografia da sessão de áudio no momento da consulta assíncrona ou do retorno. */
internal data class SessaoAudioSnapshot(
    val livroId: String?,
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
        inicial: SessaoAudioSnapshot,
        atual: SessaoAudioSnapshot,
    ): Boolean {
        val guidedTrocada = atual.guidedAtiva &&
            (!inicial.guidedAtiva || atual.guidedCaminho != inicial.guidedCaminho)
        val playerTrocado = atual.playerCaminho != null &&
            atual.playerCaminho != inicial.playerCaminho
        return tokenSolicitado == tokenAtual &&
            emPrimeiroPlano &&
            atual.livroId == inicial.livroId &&
            !guidedTrocada &&
            !playerTrocado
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

/**
 * Quando o audiobook vinculado não pode ser acessado ou sumiu, oferece escolha explícita:
 * selecionar o arquivo novamente ou usar leitura guiada, sem iniciar síntese online sozinho.
 */
internal fun mostrarDialogoAudioIndisponivel(
    activity: AppCompatActivity,
    acessoPerdido: Boolean,
    aoSelecionarNovamente: () -> Unit,
    aoUsarGuiada: () -> Unit,
) {
    val msgRes = if (acessoPerdido) R.string.audio_acesso_perdido_msg else R.string.audio_ausente_msg
    activity.mostrarDialogo(
        AlertDialog.Builder(activity)
            .setTitle(R.string.audio_indisponivel_titulo)
            .setMessage(msgRes)
            .setPositiveButton(R.string.audio_selecionar_novamente) { _, _ -> aoSelecionarNovamente() }
            .setNeutralButton(R.string.audio_usar_guiada) { _, _ -> aoUsarGuiada() }
            .setNegativeButton(android.R.string.cancel, null)
    )
}

/** Persiste a permissão de leitura (quando suportada) e revincula [uri] ao texto de [livro] em IO. */
internal suspend fun vincularAudioSelecionado(activity: AppCompatActivity, livro: LivroBiblioteca, uri: Uri) {
    withContext(Dispatchers.IO) {
        runCatching {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val caminhoTexto = BibliotecaStore.arquivoDo(activity.applicationContext, livro).absolutePath
        LinkedBookStore.vincular(activity.applicationContext, caminhoTexto, uri.toString())
    }
}

internal fun snapshotSessaoAudioAtual(livroId: String?) = SessaoAudioSnapshot(
    livroId = livroId,
    guidedAtiva = GuidedPlaybackBridge.activeState.value != null,
    guidedCaminho = GuidedPlaybackBridge.caminhoArquivo,
    playerCaminho = PlayerStateHolder.state.value.caminho,
)

internal fun alternarGuiadaOuAbrir(
    manager: GuidedReadingManager,
    aoAbrirGuiada: () -> Unit,
) {
    if (manager.state.value.isPlaying) {
        GuidedPlaybackBridge.cancelarRetomadaAutomatica()
        manager.pause()
    } else {
        manager.resume()
        val depois = manager.state.value
        if (!depois.isPlaying && !depois.isLoading) aoAbrirGuiada()
    }
}

internal fun despacharAcaoAudioContinuar(
    activity: AppCompatActivity,
    livro: LivroBiblioteca,
    estadoAudio: EstadoAudioDoLivro,
    playerAgora: String?,
    aoAbrirGuiada: () -> Unit,
    aoSelecionarNovamente: () -> Unit,
) {
    when (DecisaoAcaoAudio.decidirAcao(estadoAudio, playerAgora, permitirTogglePlayer = true)) {
        AcaoAposResolucaoAudio.ALTERNAR_PLAY_PAUSE_PLAYER -> activity.startService(
            Intent(activity, AudioPlayerService::class.java)
                .setAction(PlayerNotificationManager.ACTION_PLAY_PAUSE)
        )
        AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK ->
            estadoAudio.caminhoDisponivel()?.let {
                AcoesDoLivro.ouvirAudiobookPronto(activity, livro, it, abrirTexto = false)
            }
        AcaoAposResolucaoAudio.ABRIR_GUIADA -> aoAbrirGuiada()
        AcaoAposResolucaoAudio.OFERECER_ACESSO_INDISPONIVEL ->
            mostrarDialogoAudioIndisponivel(activity, acessoPerdido = true, aoSelecionarNovamente, aoAbrirGuiada)
        AcaoAposResolucaoAudio.OFERECER_AUSENTE ->
            mostrarDialogoAudioIndisponivel(activity, acessoPerdido = false, aoSelecionarNovamente, aoAbrirGuiada)
    }
}
