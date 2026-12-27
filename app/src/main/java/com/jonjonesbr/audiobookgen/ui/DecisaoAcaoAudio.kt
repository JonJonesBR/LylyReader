package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.data.ResolutorAudioDoLivro
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.service.PlayerNotificationManager
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    manager: GuidedPlayerManager,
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

internal suspend fun despacharAcaoAudioContinuar(
    activity: AppCompatActivity,
    livro: LivroBiblioteca,
    estadoAudio: EstadoAudioDoLivro,
    aoAbrirGuiada: () -> Unit,
    aoSelecionarNovamente: () -> Unit,
) {
    val playerAgora = PlayerStateHolder.state.value.caminho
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

internal fun atualizarItemVerificandoAudio(
    adapter: BibliotecaAdapter,
    livroId: String,
    verificando: Boolean,
) {
    val lista = adapter.currentList
    val i = lista.indexOfFirst { it is ItemBiblioteca.Continuar && it.livro.id == livroId }
    val cartao = lista.getOrNull(i) as? ItemBiblioteca.Continuar ?: return
    if (cartao.verificandoAudio == verificando) return
    adapter.submitList(lista.toMutableList().also { it[i] = cartao.copy(verificandoAudio = verificando) })
}

/** Gerencia a consulta assíncrona do audiobook do cartão Continuar fora de [MeusLivrosActivity]. */
internal class ControladorAudioContinuar(
    private val activity: AppCompatActivity,
    private val adapter: () -> BibliotecaAdapter,
    private val idContinuarAtual: () -> String?,
    private val aoAbrirGuiada: (LivroBiblioteca) -> Unit,
    private val aoRecarregar: () -> Unit,
) {
    private var job: Job? = null
    private var token: Long = 0L
    var verificandoId: String? = null
        private set
    private var livroParaRevincular: LivroBiblioteca? = null

    private val seletor: ActivityResultLauncher<Array<String>> =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val alvo = livroParaRevincular
            livroParaRevincular = null
            if (uri != null && alvo != null) {
                activity.lifecycleScope.launch {
                    vincularAudioSelecionado(activity, alvo, uri)
                    if (!activity.isFinishing && !activity.isDestroyed) aoRecarregar()
                }
            }
        }

    fun cancelar() {
        job?.cancel()
        job = null
        token++
        val anterior = verificandoId
        verificandoId = null
        if (anterior != null) atualizarItemVerificandoAudio(adapter(), anterior, false)
    }

    fun aoTocar(livro: LivroBiblioteca, guiadaAberta: Boolean) {
        val manager = GuidedPlaybackBridge.manager
        if (manager != null && guiadaAberta) {
            alternarGuiadaOuAbrir(manager) { aoAbrirGuiada(livro) }
            return
        }
        job?.cancel()
        val reqToken = ++token
        val inicial = snapshotSessaoAudioAtual(livro.id)
        verificandoId = livro.id
        atualizarItemVerificandoAudio(adapter(), livro.id, true)
        job = activity.lifecycleScope.launch {
            try {
                val estadoAudio = ResolutorAudioDoLivro.resolver(activity.applicationContext, livro)
                val atual = snapshotSessaoAudioAtual(idContinuarAtual())
                val ativo = !activity.isFinishing && !activity.isDestroyed &&
                    activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                if (DecisaoAcaoAudio.retornoAindaValido(reqToken, token, ativo, inicial, atual)) {
                    despacharAcaoAudioContinuar(
                        activity,
                        livro,
                        estadoAudio,
                        aoAbrirGuiada = { aoAbrirGuiada(livro) },
                        aoSelecionarNovamente = {
                            livroParaRevincular = livro
                            seletor.launch(arrayOf("audio/*"))
                        },
                    )
                }
            } finally {
                if (reqToken == token) {
                    verificandoId = null
                    atualizarItemVerificandoAudio(adapter(), livro.id, false)
                }
            }
        }
    }
}
