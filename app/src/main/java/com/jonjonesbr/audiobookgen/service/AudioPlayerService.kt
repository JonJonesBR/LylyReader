package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.ContadorDeEscuta
import com.jonjonesbr.audiobookgen.domain.AudiobookLibraryUseCase
import com.jonjonesbr.audiobookgen.domain.CapituloAudio
import com.jonjonesbr.audiobookgen.domain.EsperaPrimeiroReady
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.domain.TextosDeNotificacao
import com.jonjonesbr.audiobookgen.domain.ehPlayPauseExterno
import com.jonjonesbr.audiobookgen.domain.reconciliarIsPlaying
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.ui.AudiobookItem
import com.jonjonesbr.audiobookgen.ui.PlayerWidget
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.VisibilidadeDoApp
import com.jonjonesbr.audiobookgen.util.calcularRecuoAutoRewind
import com.jonjonesbr.audiobookgen.util.capituloAnteriorMs
import com.jonjonesbr.audiobookgen.util.caminhoPermitido
import com.jonjonesbr.audiobookgen.util.ehUriSafDoApp
import com.jonjonesbr.audiobookgen.util.uriSafPermitidaNoAparelho
import com.jonjonesbr.audiobookgen.util.podeNavegar
import com.jonjonesbr.audiobookgen.util.proximoCapituloMs
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.FileObserver
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * Player do audiolivro convertido. Desde a Fase 5 (item 3, Android Auto) é um
 * [MediaLibraryService] (media3) — expõe a biblioteca de audiobooks pro carro e usa
 * [ExoPlayer] (antes era [android.media.MediaPlayer] cru). Toda a lógica de domínio
 * (auto-rewind, fade do sleep timer, duck de foco, capítulos, estatísticas, widget)
 * permanece igual — só as chamadas primitivas de player mudaram.
 *
 * O [ExoPlayer] é criado UMA VEZ (não recriado por faixa, diferente do `MediaPlayer` de
 * antes) porque a [MediaSession] media3 fica vinculada a uma única instância de [Player] —
 * trocar de audiobook substitui o item ([iniciar]), não o player. Isso também unifica o
 * caminho de bookkeeping (chapter marks, retomada de progresso, notificação): tanto
 * [iniciar] (chamado pela UI do app) quanto uma seleção feita no Android Auto (que resolve
 * o item em [onAddMediaItems] e deixa o framework aplicá-lo no mesmo player) disparam o
 * mesmo [Player.Listener.onMediaItemTransition].
 */
// Serviço central de playback + biblioteca navegável do Android Auto: a contagem alta de
// funções é a superfície real de um MediaLibraryService (lifecycle, comandos de transporte,
// callbacks de biblioteca, bookkeeping de domínio) — fragmentar mais não ajudaria a leitura.
// Já estava suprimido antes da migração (baseline tinha essa chave p/ "AudioPlayerService : Service";
// mudou de superclasse, a chave não casa mais).
internal enum class AcaoWidgetResolvida {
    EXECUTAR_NA_FAIXA_ATUAL,
    RETOMAR_CAMINHO_DO_INTENT,
    ENCERRAR_SEM_FAIXA
}

internal const val TICK_INTERVAL_PLAYER_MS = 500L
internal const val TICK_INTERVAL_PLAYER_BG_MS = 5_000L
internal const val MAX_DELTA_ESCUTA_MS = 10_000L

internal fun intervaloTickPlayerMs(appVisivel: Boolean, monitorado: Boolean = true): Long =
    if (!monitorado || appVisivel) TICK_INTERVAL_PLAYER_MS else TICK_INTERVAL_PLAYER_BG_MS

internal fun calcularDeltaEscutaMs(agoraMonoMs: Long, anteriorMonoMs: Long): Long =
    (agoraMonoMs - anteriorMonoMs).coerceIn(0L, MAX_DELTA_ESCUTA_MS)

internal fun resolverAcaoWidget(
    temFaixaAtiva: Boolean,
    caminhoExtra: String?,
    caminhoValido: (String) -> Boolean
): AcaoWidgetResolvida = when {
    temFaixaAtiva -> AcaoWidgetResolvida.EXECUTAR_NA_FAIXA_ATUAL
    !caminhoExtra.isNullOrBlank() && caminhoValido(caminhoExtra) -> AcaoWidgetResolvida.RETOMAR_CAMINHO_DO_INTENT
    else -> AcaoWidgetResolvida.ENCERRAR_SEM_FAIXA
}

@Suppress("TooManyFunctions")
@OptIn(UnstableApi::class)
class AudioPlayerService : MediaLibraryService() {

    companion object {
        const val ACTION_INICIAR    = "com.jonjonesbr.audiobookgen.INICIAR"
        const val EXTRA_CAMINHO     = "extra_caminho"
        const val EXTRA_NOME        = "extra_nome"
        /** Posição (ms) em que o ACTION_INICIAR começa; sem ela, volta à posição salva do livro. */
        const val EXTRA_POSICAO_MS  = "extra_posicao_ms"

        /** Instância viva (um player por processo), para a leitura guiada fechar o audiobook ao começar a tocar. */
        @Volatile private var instancia: AudioPlayerService? = null

        /**
         * Fecha o player do audiobook (salvando onde parou) se houver um aberto: leitura guiada e audiobook nunca
         * ficam abertos juntos, senão o mini player mostrava os dois. Pode ser chamado de qualquer thread; o
         * ExoPlayer só é tocado na principal.
         */
        fun fecharSeAberto() {
            val servico = instancia ?: return
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (servico._state.value.caminho.isNotBlank()) servico.fecharPlayer()
            }
        }
        private const val TAG       = "AudioPlayerService"
        private const val MEDIA_ROOT_ID = "root"

        private const val VOLUME_DUCK = 0.2f
        /** Sem marcas de capítulo, recuar/avançar pula 15s (T4.4). */
        private const val PULO_SEM_CAPITULO_MS = 15_000
        private const val INTERVALO_SALVAR_PROGRESSO_MS = 5_000
        /** Validade do cache da biblioteca usado pelo Android Auto (limita o tempo de dado desatualizado). */
        private const val VALIDADE_CACHE_BIBLIOTECA_MS = 60_000L
    }

    inner class AudioBinder : Binder() {
        fun getService(): AudioPlayerService = this@AudioPlayerService
    }

    private val binder = AudioBinder()
    private lateinit var exoPlayer: ExoPlayer
    private var timbreAtual = com.jonjonesbr.audiobookgen.player.TimbreVoz.PADRAO
    private val agudos = com.jonjonesbr.audiobookgen.player.AgudosNoEqualizador()
    private lateinit var mediaLibrarySession: MediaLibrarySession
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val persistenciaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tickJob: Job? = null
    private var prontoJob: Job? = null
    private var autorJob: Job? = null
    private var ultimoPausadoEmMs: Pair<String, Long>? = null
    private var fileObserver: FileObserver? = null
    private var arrastandoSeek = false
    private var concluido = false
    private val esperaReady = EsperaPrimeiroReady()
    // Caminho do item que de fato passou por prepararNovoItem() — distinto de
    // _state.value.caminho, que iniciar() escreve OTIMISTICAMENTE (feedback imediato de UI)
    // antes do ExoPlayer confirmar a troca via onMediaItemTransition. Ver comentário lá.
    private var caminhoPreparado: String? = null
    // Posição pedida por iniciar(…, posicaoInicialMs) e o caminho dela: aoFicarPronto() a usa no lugar da posição salva
    // (só para esse caminho, e uma vez).
    private var posicaoPedida: Pair<String, Long>? = null
    private var ultimoSalvarProgressoMs = 0L
    private val contadorDeEscuta = ContadorDeEscuta { appPrefs.registroDeEstatisticas }
    private var capitulosAtual: List<CapituloAudio> = emptyList()
    // Último estado enviado ao widget pelo tick: só redesenha quando tocando ou o nome mudam
    // (antes era a cada 500ms, mesmo sem mudança, gastando bateria).
    private var ultimoWidgetTocando: Boolean? = null
    private var ultimoWidgetNome: String? = null

    /** Biblioteca já listada, com os mediaIds para validação rápida. Snapshot imutável. */
    private class BibliotecaCacheada(
        val itens: List<AudiobookItem>,
        val ids: Set<String>,
        val geradaEmMs: Long,
    )

    // Cache da biblioteca para os callbacks de navegação: evita recalcular a duração de todos os
    // livros (MediaMetadataRetriever) a cada onGetChildren/onAddMediaItems. Lido e escrito só no
    // thread principal (callbacks da media3 e serviceScope são Main); @Volatile dá visibilidade.
    @Volatile private var bibliotecaCacheada: BibliotecaCacheada? = null
    // Incrementado a cada invalidação: uma carga iniciada antes dela não sobrescreve o cache.
    @Volatile private var geracaoCache = 0

    private var estavaTocandoAntesDoFoco = false

    // Verdadeiro enquanto o próprio app muda playWhenReady (pause/play abaixo). O listener
    // onPlayWhenReadyChanged é síncrono nessas chamadas: com esta flag ele não repete o
    // bookkeeping que o caminho interno já faz (progresso, marcarPausa, auto-rewind).
    private var mudancaPlayInterna = false

    // Fator de fade-out do sleep timer (1f = volume cheio); combinado com o volume de
    // "duck" do foco de áudio para as duas reduções de volume não se sobrescreverem.
    private var fadeVolumeFactor = 1f

    private val appPrefs by lazy { AppPrefs(applicationContext) }

    private val ultimoAudiobook by lazy { UltimoAudiobookTocado(this, appPrefs, ::caminhoAceitoParaTocar) }

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> get() = _state.asStateFlow()

    // Autor do livro e artista da etiqueta, guardados por caminho: o texto da notificação é montado no tick e no
    // listener, e não pode ir ao disco ou ao player a cada vez. Só a faixa atual importa (o par traz o caminho).
    @Volatile private var autorDoLivroCache: Pair<String, String?>? = null
    @Volatile private var artistaDaEtiqueta: Pair<String, String?>? = null

    private val playerNotificationManager by lazy {
        PlayerNotificationManager(
            context = applicationContext,
            obterEstado = { _state.value },
            obterAutor = { autorParaNotificacao() },
            mediaSession = mediaLibrarySession,
            onStartForeground = { notif ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(PlayerNotificationManager.NOTIF_PLAYER_ID, notif,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(PlayerNotificationManager.NOTIF_PLAYER_ID, notif)
                }
            },
        )
    }

    private val audioFocusController by lazy {
        AudioFocusController(
            context = applicationContext,
            onFocusLost = {
                if (exoPlayer.isPlaying) {
                    emMudancaPlayInterna { exoPlayer.pause() }
                    marcarPausa()
                    _state.update { it.copy(isPlaying = false) }
                    PlayerStateHolder.update(_state.value)
                    playerNotificationManager.atualizarNotificacao()
                }
                estavaTocandoAntesDoFoco = false
            },
            onFocusLostTransient = {
                estavaTocandoAntesDoFoco = exoPlayer.isPlaying
                if (exoPlayer.isPlaying) {
                    emMudancaPlayInterna { exoPlayer.pause() }
                    marcarPausa()
                    _state.update { it.copy(isPlaying = false) }
                    PlayerStateHolder.update(_state.value)
                    playerNotificationManager.atualizarNotificacao()
                }
            },
            onFocusGained = {
                exoPlayer.volume = fadeVolumeFactor
                if (estavaTocandoAntesDoFoco) {
                    if (!exoPlayer.isPlaying) {
                        emMudancaPlayInterna { exoPlayer.play() }
                        exoPlayer.playbackParameters = parametros(_state.value.speed)
                        aplicarAutoRewindNoResume()
                        _state.update { it.copy(isPlaying = true) }
                        PlayerStateHolder.update(_state.value)
                        playerNotificationManager.atualizarNotificacao()
                    }
                    estavaTocandoAntesDoFoco = false
                }
            },
            onDuck = {
                exoPlayer.volume = VOLUME_DUCK * fadeVolumeFactor
            },
        )
    }

    /**
     * Envolve o ExoPlayer real só pra fazer os comandos de skip (Bluetooth/wearables/Android
     * Auto — "próximo"/"anterior") navegarem por CAPÍTULO em vez do comportamento padrão de
     * troca de item de playlist (não se aplica aqui — só tocamos 1 item por vez). Escopo
     * mínimo deliberado: só sobrescreve o que precisa, delega tudo mais via super (a doc do
     * media3 avisa que [ForwardingPlayer] é fácil de errar se você mexer em mais do que
     * o necessário).
     */
    private inner class ChapterAwarePlayer(player: Player) : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .build()

        override fun isCommandAvailable(command: Int): Boolean =
            command == Player.COMMAND_SEEK_TO_NEXT ||
                command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                super.isCommandAvailable(command)

        override fun seekToNext() = proximoCapitulo()
        override fun seekToPrevious() = capituloAnterior()

        // Pausa da pessoa (fone, relógio, Android Auto, tela de bloqueio) com o foco adiado: o ExoPlayer já está
        // pausado pelo app, então o onPlayWhenReadyChanged não roda. Sem zerar a flag, o onFocusGained tocaria
        // sozinho, contra a pausa dela.
        override fun pause() {
            estavaTocandoAntesDoFoco = false
            super.pause()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (!playWhenReady) estavaTocandoAntesDoFoco = false
            super.setPlayWhenReady(playWhenReady)
        }
    }

    private val librarySessionCallback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            // Cada conexão de navegador (ex.: Android Auto) começa aqui: lista de novo.
            invalidarBibliotecaCacheada()
            val root = MediaItem.Builder()
                .setMediaId(MEDIA_ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(getString(R.string.app_name))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (parentId != MEDIA_ROOT_ID) {
                return Futures.immediateFuture(
                    LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_BAD_VALUE)
                )
            }
            // Só controladores confiáveis listam a biblioteca (play/pause continua livre).
            if (!controladorPodeNavegar(browser)) {
                return Futures.immediateFuture(
                    LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_PERMISSION_DENIED)
                )
            }
            val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            serviceScope.launch {
                val itens = obterBiblioteca().itens.map { it.paraMediaItem() }
                future.set(LibraryResult.ofItemList(ImmutableList.copyOf(itens), params))
            }
            return future
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            // Controlador sem permissão de navegação não adiciona nada (lista vazia = no-op).
            if (!controladorPodeNavegar(controller)) {
                return Futures.immediateFuture(emptyList())
            }
            // Só aceita itens que existem na biblioteca: o mediaId vira Uri apenas se listado.
            val future = SettableFuture.create<List<MediaItem>>()
            serviceScope.launch {
                var biblioteca = obterBiblioteca()
                // mediaId fora do cache pode ser livro novo: relista uma vez antes de recusar.
                if (mediaItems.any { it.mediaId !in biblioteca.ids }) {
                    invalidarBibliotecaCacheada()
                    biblioteca = obterBiblioteca()
                }
                val resolvidos = mediaItems
                    .filter { it.mediaId in biblioteca.ids }
                    .map { item -> item.buildUpon().setUri(uriPara(item.mediaId)).build() }
                future.set(resolvidos)
            }
            return future
        }

        // Fone, painel ou relógio mandam play sem mídia carregada (app encerrado): devolve o último audiolivro, na
        // posição salva; a sessão o carrega e toca. O sistema também chama isto depois de ligar o aparelho, só para
        // desenhar o cartão do painel, sem tocar: por isso nada aqui muda a tela nem entra em primeiro plano. O estado
        // do item vem do onMediaItemTransition e do aoFicarPronto, como em qualquer reprodução.
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Com a leitura guiada ativa, quem responde ao botão é a sessão dela: não troca o livro por baixo.
            val retomada = if (GuidedPlaybackBridge.manager == null) ultimoAudiobook.retomada() else null
            if (retomada == null) {
                encerrarSemMidia()
                return Futures.immediateFailedFuture(IllegalStateException("Nada para retomar"))
            }
            val itens = listOf(montarItem(retomada.caminho, retomada.nome))
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(itens, 0, retomada.posicaoMs))
        }
    }

    private val notificationProvider = object : MediaNotification.Provider {
        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback
        ): MediaNotification = MediaNotification(
            PlayerNotificationManager.NOTIF_PLAYER_ID,
            playerNotificationManager.construirNotificacaoAtual()
        )

        override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle) = false
    }

    /**
     * Autor do livro vinculado ao MP3 [caminho] (ver [LinkedBookStore]), calculado uma vez por faixa. Null se o MP3
     * não é de um livro da biblioteca ou o autor está vazio. O runCatching cobre o canonicalPath, que pode lançar
     * IOException.
     */
    private fun autorDoLivro(caminho: String): String? {
        autorDoLivroCache?.takeIf { it.first == caminho }?.let { return it.second }
        autorDoLivroCache = caminho to null
        autorJob?.cancel()
        autorJob = serviceScope.launch {
            val autor = withContext(Dispatchers.IO) {
                runCatching {
                    LinkedBookStore.textoVinculado(applicationContext, caminho)
                        ?.let { BibliotecaStore.autorPorCaminho(applicationContext, it) }
                }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (autorDoLivroCache?.first == caminho) {
                autorDoLivroCache = caminho to autor
                if (_state.value.caminho == caminho && autor != null) {
                    playerNotificationManager.atualizarNotificacao()
                }
            }
        }
        return null
    }

    /** Autor mostrado na notificação da faixa atual (livro vinculado, senão a etiqueta do MP3). Null sem faixa. */
    private fun autorParaNotificacao(): String? {
        val caminho = _state.value.caminho
        if (caminho.isBlank()) return null
        val etiqueta = artistaDaEtiqueta?.takeIf { it.first == caminho }?.second
        return TextosDeNotificacao.autorNoPlayer(autorDoLivro(caminho), etiqueta)
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val caminho = mediaItem?.mediaId ?: return
            // Bug real encontrado em device (2026-09-16): comparar contra _state.value.caminho
            // aqui SEMPRE dava match e pulava prepararNovoItem() pra QUALQUER item novo — iniciar()
            // já escreve state.caminho=caminho otimisticamente ANTES de setMediaItem() (feedback
            // imediato de UI), então por essa comparação "o item já era o mesmo" mesmo sendo a
            // primeira vez. Resultado: esperaReady.aguardando nunca virava true, aoFicarPronto() nunca
            // rodava — duração/posição/tick nunca inicializavam (mini-player preso em "0:00/0:00"
            // e barra parada, mesmo tocando de verdade — a notificação media3 não depende disso,
            // por isso só o mini-player era afetado). caminhoPreparado só é escrito por
            // prepararNovoItem(), nunca otimisticamente — reflete de verdade o último item preparado.
            if (caminhoPreparado == caminho) return
            val nome = mediaItem.mediaMetadata.title?.toString() ?: File(caminho).nameWithoutExtension
            prepararNovoItem(caminho, nome)
        }

        // Etiqueta do MP3 (ID3) guardada para a notificação. Sem atualizarNotificacao(): fecharPlayer() faz
        // clearMediaItems, que dispara este evento, e a notificação seria recriada depois de fechada.
        // O próximo refresh já pega o valor.
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            artistaDaEtiqueta = (exoPlayer.currentMediaItem?.mediaId ?: return) to mediaMetadata.artist?.toString()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> if (esperaReady.aoFicarReady()) {
                    aoFicarPronto()
                }
                // Sem item não há o que terminar: a sessão dá play mesmo quando a retomada falha
                // (onPlaybackResumption), e a playlist vazia também chega aqui. A notificação voltaria, sem título.
                Player.STATE_ENDED -> if (exoPlayer.mediaItemCount > 0) aoTerminar()
                else -> {}
            }
        }

        // Play/pause vindo de fora (notificação, fone, Bluetooth, tela de bloqueio) não passa
        // pelo alternarPlayPause(): sem isto o ícone do mini-player não acompanhava.
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Play de fora (notificação, fone, Bluetooth, relógio) também pede o foco antes de tocar; sem foco fica
            // pausado e o bookkeeping de play não roda (o auto-rewind é calculado quando o play valer).
            val pedidoDeFora = playWhenReady && !mudancaPlayInterna && exoPlayer.mediaItemCount > 0
            if (pedidoDeFora && !pedirFocoAntesDeTocar()) return
            if (ehPlayPauseExterno(
                    mudancaInterna = mudancaPlayInterna,
                    playbackEnded = exoPlayer.playbackState == Player.STATE_ENDED,
                    caminhoVazio = _state.value.caminho.isBlank(),
                )
            ) {
                aplicarBookkeepingPlayPauseExterno(playWhenReady)
            }
            // Audiobook começou a tocar (mini player, notificação, fone…): encerra a leitura guiada, um player
            // por vez. Só pausar deixava a barra dela aberta junto com o mini player do audiobook.
            // Só com mídia carregada: um "play" de botão de mídia/fone com a playlist vazia (audiobook já fechado
            // pela leitura guiada) não pode matar a leitura guiada que está tocando.
            if (playWhenReady && exoPlayer.mediaItemCount > 0) {
                encerrarLeituraGuiada()
                ultimoAudiobook.gravar(_state.value.caminho, _state.value.trackName)
            }
            reconciliarEstadoPlay()
        }

        @Suppress("TooGenericExceptionCaught") // a pausa é melhor esforço dentro do callback de erro
        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Erro no ExoPlayer: ${error.message}", error)
            // Sem isso, um erro antes de STATE_READY deixava esperaReady.aguardando travado em true:
            // aoFicarPronto() nunca rodaria pra este item (sem notificação, sem tick, sem
            // capítulos), mesmo que uma tentativa seguinte tivesse sucesso.
            esperaReady.aoErro()
            try {
                if (exoPlayer.isPlaying) emMudancaPlayInterna { exoPlayer.pause() }
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao pausar após erro no ExoPlayer", e)
            }
            // Feedback visível (P1): sem isso o erro ia só pro Logcat — notificação e
            // mini-player mostravam "Pausado" normal, e o usuário ficava num loop de tap
            // silencioso (retry abaixo re-tenta, mas sem explicação do motivo).
            _state.update { it.copy(isPlaying = false, erroMensagem = getString(R.string.player_erro_reproducao)) }
            PlayerStateHolder.update(_state.value)
            playerNotificationManager.atualizarNotificacao()
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        inicializarPlayer()
        instancia = this
        setMediaNotificationProvider(notificationProvider)

        soneca.observar(
            serviceScope,
            atualizar = { playerNotificationManager.atualizarNotificacao() },
            volume = { fator ->
                fadeVolumeFactor = fator
                exoPlayer.volume = fator
            },
            pausar = { alternarPlayPause() },
        )
    }

    private fun inicializarPlayer() {
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        exoPlayer = ExoPlayer.Builder(applicationContext).build().apply {
            setAudioAttributes(audioAttrs, false)
            // Fone desconectado (cabo ou Bluetooth) pausa o audiobook, em vez de o som passar ao alto-falante.
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
            addListener(playerListener)
        }
        mediaLibrarySession = MediaLibrarySession.Builder(this, ChapterAwarePlayer(exoPlayer), librarySessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = mediaLibrarySession

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent) ?: binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // MediaSessionService.onStartCommand() devolve START_STICKY — se o processo morrer
            // (ex.: gerenciador de bateria do MIUI matando o app "fechado por completo") enquanto
            // este serviço tocava em primeiro plano, o Android tenta reiniciá-lo sozinho com
            // intent=null. Sem esse branch, nenhuma ação do "when" abaixo batia, iniciar() nunca
            // era chamado e o serviço ficava "zumbi": vivo, sem notificação, sem tocar nada —
            // bug real relatado pelo usuário (player some da barra de notificações,
            // principalmente depois de fechar o app por completo e reabrir). Sem estado de
            // playback pra restaurar aqui, para o serviço de forma limpa: a próxima ação real do
            // usuário (play) sobe um serviço novo, correto, com notificação.
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_INICIAR    -> {
                val caminho = intent.getStringExtra(EXTRA_CAMINHO)
                // O serviço é exportado: qualquer app pode mandar ACTION_INICIAR. Só toca o que
                // está nas pastas do app (filesDir, Downloads, MediaStore, pasta SAF escolhida).
                if (caminho == null || !caminhoAceitoParaTocar(caminho)) {
                    Log.w(TAG, "ACTION_INICIAR recusado: sem caminho ou fora das pastas permitidas")
                    // startForegroundService exige startForeground em ~5 s, senão o sistema derruba
                    // o processo. Por isso o serviço vira foreground antes de encerrar. Só encerra
                    // se não estiver tocando, para não parar a reprodução atual.
                    playerNotificationManager.iniciarForeground()
                    if (!exoPlayer.isPlaying) stopSelf(startId)
                    return START_NOT_STICKY
                }
                val nome    = intent.getStringExtra(EXTRA_NOME) ?: File(caminho).nameWithoutExtension
                val posicaoInicial = intent.getLongExtra(EXTRA_POSICAO_MS, -1L).takeIf { it >= 0L }
                iniciar(caminho, nome, posicaoInicial)
            }
            // Botão do fone ou do painel com o app encerrado, vindo do MediaButtonReceiver por startForegroundService:
            // entra em primeiro plano já, haja ou não o que retomar (onPlaybackResumption encerra se não houver).
            Intent.ACTION_MEDIA_BUTTON -> playerNotificationManager.iniciarForeground()
            PlayerNotificationManager.ACTION_PLAY_PAUSE ->
                executarAcaoComFaixaOuRetomar(intent, startId) { alternarPlayPause() }
            PlayerNotificationManager.ACTION_RECUAR ->
                executarAcaoComFaixaOuRetomar(intent, startId) { capituloAnterior() }
            PlayerNotificationManager.ACTION_AVANCAR ->
                executarAcaoComFaixaOuRetomar(intent, startId) { proximoCapitulo() }
            PlayerNotificationManager.ACTION_SONECA     -> {
                soneca.alternarPreset()
                playerNotificationManager.atualizarNotificacao()
            }
            PlayerNotificationManager.ACTION_FECHAR     -> fecharPlayer()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * Atende comandos vindos do widget (disparados com `PendingIntent.getForegroundService`): garante
     * o contrato de primeiro plano e, se o processo tiver sido encerrado antes do toque, retoma a
     * faixa informada no Intent ou atualiza/fecha o widget se não houver mais mídia válida.
     */
    private fun executarAcaoComFaixaOuRetomar(intent: Intent, startId: Int, acao: () -> Unit) {
        playerNotificationManager.iniciarForeground()
        val caminhoExtra = intent.getStringExtra(EXTRA_CAMINHO)
        when (resolverAcaoWidget(
            temFaixaAtiva = _state.value.caminho.isNotBlank() || exoPlayer.mediaItemCount > 0,
            caminhoExtra = caminhoExtra,
            caminhoValido = ::caminhoAceitoParaTocar
        )) {
            AcaoWidgetResolvida.EXECUTAR_NA_FAIXA_ATUAL -> acao()
            AcaoWidgetResolvida.RETOMAR_CAMINHO_DO_INTENT -> {
                val caminhoSeguro = caminhoExtra!!
                val nomeExtra = intent.getStringExtra(EXTRA_NOME) ?: File(caminhoSeguro).nameWithoutExtension
                iniciar(caminhoSeguro, nomeExtra)
            }
            AcaoWidgetResolvida.ENCERRAR_SEM_FAIXA -> {
                Log.w(TAG, "Ação de mídia sem faixa carregada (${intent.action}); encerrando serviço")
                PlayerWidget.atualizarWidget(applicationContext)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
    }

    override fun onDestroy() {
        if (instancia === this) instancia = null
        serviceScope.cancel()
        salvarProgresso()
        if (exoPlayer.isPlaying) marcarPausa()
        tickJob?.cancel()
        fileObserver?.stopWatching()
        audioFocusController.abandonar()
        mediaLibrarySession.release()
        agudos.liberar()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        super.onDestroy()
    }

    /** Velocidade escolhida e o tom do audiobook (o tom muda sem mudar a velocidade). */
    private fun parametros(velocidade: Float) = PlaybackParameters(velocidade, timbreAtual.fatorDeTom)

    /** Tom e agudos gravados na geração deste audiobook ([TimbreAudiobookStore]), aplicados ao tocar. */
    private fun aplicarTimbre(timbre: com.jonjonesbr.audiobookgen.player.TimbreVoz) {
        timbreAtual = timbre
        runCatching { exoPlayer.playbackParameters = parametros(_state.value.speed) }
            .onFailure { Log.w(TAG, "Falha ao aplicar o tom do audiobook", it) }
        agudos.aplicar(exoPlayer.audioSessionId, timbreAtual.agudosDb)
    }

    // ── API pública ───────────────────────────────────────────────────────────

    /**
     * Toca [caminho] no player já existente — chamado pela UI do app (mini-player, leitor, etc.).
     * Com [posicaoInicialMs], começa dali em vez da posição salva (ex.: "Ouvir" a partir do parágrafo lido).
     */
    fun iniciar(caminho: String, nome: String, posicaoInicialMs: Long? = null) {
        encerrarLeituraGuiada()
        // Antes de qualquer troca: o mesmo arquivo já preparado e não concluído não passa por prepararNovoItem().
        val mesmoArquivoPreparado = caminhoPreparado == caminho && !concluido
        posicaoPedida = posicaoInicialMs?.let { caminho to it }
        // Garante ciclo de vida "started" para sobreviver ao unbind quando o app é minimizado.
        // Sem isso, o Android mata o serviço ao fazer unbindService() no onStop() da Activity.
        startService(Intent(this, AudioPlayerService::class.java))
        // Reflete o item novo na UI/notificação imediatamente (o onMediaItemTransition é
        // async) e limpa o erro de playback do item anterior.
        _state.update { it.copy(trackName = nome, caminho = caminho, erroMensagem = null, isVisible = true) }
        // Replay do MESMO audiobook já concluído: setMediaItem com o mesmo mediaId não dispara
        // onMediaItemTransition, então o reset de prepararNovoItem() nunca roda — salvarProgresso/
        // marcarPausa ficavam desativados (concluido=true) e capítulos/estatísticas não reiniciavam.
        // Compara contra caminhoPreparado (não _state.value.caminho, que a linha acima acabou
        // de sobrescrever para QUALQUER item — usar state aqui faria este branch disparar
        // também pra um livro novo, não só pra replay de verdade).
        if (concluido && caminhoPreparado == caminho) {
            prepararNovoItem(caminho, nome)
        }
        val item = montarItem(caminho, nome)
        // Garante foreground + notificação desde o primeiro momento (inclusive em falha
        // imediata de prepare): sem isso um erro antes do primeiro ready deixava o serviço
        // started sem FGS e a notificação podia nem existir — a falha ficava invisível.
        playerNotificationManager.iniciarForeground()
        try {
            exoPlayer.setMediaItem(item)
            exoPlayer.playbackParameters = parametros(_state.value.speed)
            exoPlayer.prepare()
            // Mesmo arquivo já pronto: o setMediaItem não troca de item, então aoFicarPronto() não roda e o seek sai
            // daqui. Se o primeiro READY ainda não chegou, posicaoPedida fica para aoFicarPronto() aplicar nele.
            if (posicaoInicialMs != null && mesmoArquivoPreparado && !esperaReady.aguardando) {
                posicaoPedida = null
                exoPlayer.seekTo(posicaoInicialMs.coerceAtLeast(0L))
            }
            // Sem foco (ex.: ligação) o item fica preparado e pausado; com foco adiado, o onFocusGained toca.
            if (pedirFocoAntesDeTocar()) emMudancaPlayInterna { exoPlayer.play() }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao iniciar: ${e.message}", e)
            // Só o nome do arquivo no log: o caminho completo revela pastas do aparelho.
            CrashLogWriter.log(e, "AudioPlayerService.iniciar", "arquivo=${File(caminho).name}, nome=$nome")
        }
    }

    /** Item do audiobook. Relê o livro.json a cada pedido: o autor pode ter sido editado na biblioteca. */
    private fun montarItem(caminho: String, nome: String): MediaItem {
        autorDoLivroCache = null
        return itemDeAudiobook(caminho, nome, uriPara(caminho), autorDoLivro(caminho))
    }

    /** Encerra o serviço iniciado só para um botão que não tinha o que tocar, sem deixar notificação. */
    private fun encerrarSemMidia() {
        if (exoPlayer.mediaItemCount > 0) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Após erro no prepare, o player volta pra STATE_IDLE e play() sozinho é no-op — prepara
     *  uma nova tentativa, re-armando o sinal de primeiro ready se o erro veio antes dele
     *  (assim aoFicarPronto() roda no próximo ready: foreground, tick e capítulos voltam). */
    private fun prepararRetomadaAposErro() {
        esperaReady.aoRetomar()
        exoPlayer.prepare()
    }

    fun alternarPlayPause() {
        try {
            if (exoPlayer.isPlaying) {
                emMudancaPlayInterna { exoPlayer.pause() }
                _state.update { it.copy(isPlaying = false) }
                salvarProgresso()
                marcarPausa()
            } else {
                // Livro concluído tocado de novo: o player ficou em STATE_ENDED e play() sozinho
                // é no-op — reinicia do começo e re-dispara aoFicarPronto (tick, capítulos,
                // foreground), em vez de deixar o play da notificação morto.
                if (concluido) {
                    concluido = false
                    esperaReady.comecar()
                    exoPlayer.seekTo(0)
                } else if (
                    exoPlayer.playbackState == Player.STATE_IDLE ||
                    exoPlayer.playerError != null
                ) {
                    // Após erro (de prepare ou de source), play() é no-op — re-prepara pra dar
                    // uma nova tentativa ao usuário e limpa a mensagem de erro exibida.
                    prepararRetomadaAposErro()
                }
                val podeTocar = pedirFocoAntesDeTocar()
                if (podeTocar) {
                    emMudancaPlayInterna { exoPlayer.play() }
                    exoPlayer.playbackParameters = parametros(_state.value.speed)
                    aplicarAutoRewindNoResume()
                }
                _state.update { it.copy(isPlaying = podeTocar, erroMensagem = null) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao alternar play/pause", e)
            CrashLogWriter.log(e, "AudioPlayerService.alternarPlayPause")
            return
        }
        PlayerStateHolder.update(_state.value)
        playerNotificationManager.atualizarNotificacao()
    }

    fun seek(posicao: Int, isArrastando: Boolean) {
        arrastandoSeek = isArrastando
        if (!isArrastando) exoPlayer.seekTo(posicao.toLong())
        _state.update { it.copy(currentPosition = posicao) }
    }

    fun seekRelativo(ms: Int) {
        val nova = (exoPlayer.currentPosition + ms).coerceIn(0L, duracaoConhecida())
        exoPlayer.seekTo(nova)
        _state.update { it.copy(currentPosition = nova.toInt()) }
    }

    /** Vai pro capítulo anterior (ou reinicia o atual); sem marcas de capítulo, recua 15s (T4.4). */
    fun capituloAnterior() {
        val alvo = capituloAnteriorMs(capitulosAtual, exoPlayer.currentPosition)
        if (alvo == null) {
            seekRelativo(-PULO_SEM_CAPITULO_MS)
            return
        }
        val nova = alvo.coerceIn(0L, duracaoConhecida())
        exoPlayer.seekTo(nova)
        _state.update { it.copy(currentPosition = nova.toInt()) }
    }

    /** Vai pro próximo capítulo; sem marcas de capítulo (ou já no último), avança 15s (T4.4). */
    fun proximoCapitulo() {
        val alvo = proximoCapituloMs(capitulosAtual, exoPlayer.currentPosition)
        if (alvo == null) {
            seekRelativo(PULO_SEM_CAPITULO_MS)
            return
        }
        val nova = alvo.coerceIn(0L, duracaoConhecida())
        exoPlayer.seekTo(nova)
        _state.update { it.copy(currentPosition = nova.toInt()) }
    }

    internal val soneca by lazy {
        SonecaAudio(appPrefs, { _state.value }) {
            if (esperaReady.aguardando || caminhoPreparado != _state.value.caminho) null
            else if (concluido) 0L else exoPlayer.currentPosition
        }
    }

    fun aplicarVelocidade(velocidade: Float) {
        _state.update { it.copy(speed = velocidade) }
        try { exoPlayer.playbackParameters = parametros(velocidade) } catch (e: Exception) {
            Log.w(TAG, "Falha ao aplicar velocidade", e)
        }
    }

    /** Encerra a leitura guiada aberta (a barra e a notificação dela somem); o leitor guarda onde ela parou. */
    private fun encerrarLeituraGuiada() {
        GuidedPlaybackBridge.manager?.stop()
        // A soneca "fim do capítulo" depende do gatilho da leitura guiada; o audiobook não o tem. Deixada armada,
        // nunca dispararia. As sonecas por tempo continuam valendo no audiobook, como antes.
        if (SleepTimerManager.fimDoCapitulo.value) SleepTimerManager.cancel()
    }

    fun fecharPlayer() {
        estavaTocandoAntesDoFoco = false
        pararInterno()
        _state.value = PlayerState()
        PlayerStateHolder.update(PlayerState())
        // Envio fora do tick: zera o cache para o próximo tick não achar que o widget já está certo.
        ultimoWidgetNome = null
        PlayerWidget.atualizarWidget(applicationContext)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ── Internos ──────────────────────────────────────────────────────────────

    private fun uriPara(caminho: String): Uri =
        Uri.parse(caminho).let { if (it.scheme == null) Uri.fromFile(File(caminho)) else it }

    /** Só navegação é restrita: play/pause e transporte seguem livres para qualquer controlador. */
    private fun controladorPodeNavegar(controlador: MediaSession.ControllerInfo): Boolean =
        podeNavegar(controlador.packageName, controlador.uid, Process.myUid(), controlador.isTrusted)

    private fun AudiobookItem.idNaBiblioteca(): String = caminho ?: uri.toString()

    /** Devolve a biblioteca do cache se ainda válida; senão lista de novo e guarda (se nenhuma
     *  invalidação ocorreu durante a carga). */
    private suspend fun obterBiblioteca(): BibliotecaCacheada {
        val atual = bibliotecaCacheada
        if (atual != null && System.currentTimeMillis() - atual.geradaEmMs < VALIDADE_CACHE_BIBLIOTECA_MS) {
            return atual
        }
        val geracao = geracaoCache
        val itens = AudiobookLibraryUseCase.listar(applicationContext)
        val nova = BibliotecaCacheada(
            itens = itens,
            ids = itens.map { it.idNaBiblioteca() }.toSet(),
            geradaEmMs = System.currentTimeMillis(),
        )
        if (geracao == geracaoCache) bibliotecaCacheada = nova
        return nova
    }

    private fun invalidarBibliotecaCacheada() {
        geracaoCache++
        bibliotecaCacheada = null
    }

    /**
     * Valida o caminho recebido em ACTION_INICIAR. Aceita arquivo sob filesDir ou Downloads,
     * URI do MediaStore, livro vinculado e documento SAF dentro de uma árvore (ou com permissão
     * própria) que o app ainda tem persistida (ver [uriSafPermitidaNoAparelho]). Qualquer outra
     * coisa (inclusive `..` e `file://` fora das raízes) é recusada.
     */
    private fun caminhoAceitoParaTocar(caminho: String): Boolean {
        val uri = Uri.parse(caminho)
        if (uri.scheme == "content") {
            if (com.jonjonesbr.audiobookgen.data.LinkedBookStore.textoVinculado(this, caminho) != null) {
                return true
            }
            val pastaDestino = appPrefs.pastaDestino?.let { Uri.parse(it) }
            if (ehUriSafDoApp(uri, pastaDestino)) return uriSafPermitidaNoAparelho(contentResolver, uri)
            return caminhoPermitido(caminho, listOf("content://media"))
        }
        val caminhoArquivo = when (uri.scheme) {
            null -> caminho
            "file" -> uri.path ?: return false
            else -> return false
        }
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return try {
            val raizesArquivo = listOf(filesDir, downloads).map { it.canonicalPath }
            caminhoPermitido(File(caminhoArquivo).canonicalPath, raizesArquivo)
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Caminho não canonicalizável recusado: ${e.message}")
            false
        }
    }

    private fun AudiobookItem.paraMediaItem(): MediaItem {
        val mediaId = idNaBiblioteca()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(nome).setIsBrowsable(false).setIsPlayable(true).build()
            )
            .build()
    }

    private fun duracaoConhecida(): Long = exoPlayer.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE

    /** Reseta o estado pro item que está entrando — chamado tanto por [iniciar] quanto por uma
     *  seleção feita no Android Auto (via [onAddMediaItems], aplicada pelo framework no mesmo player). */
    private fun prepararNovoItem(caminho: String, nome: String) {
        tickJob?.cancel()
        prontoJob?.cancel()
        autorJob?.cancel()
        fileObserver?.stopWatching()
        fileObserver = null
        concluido = false
        esperaReady.comecar()
        caminhoPreparado = caminho
        soneca.aoTrocarFaixa(caminho)
        // Sem resetar isso aqui, uma troca de audiobook sem fechar o player antes herdava
        // capítulos do livro ANTERIOR (skip de capítulo saltava pra marca errada) e continuava
        // somando minutos ouvidos do livro anterior nas estatísticas do novo.
        capitulosAtual = emptyList()
        contadorDeEscuta.zerar()
        ultimoSalvarProgressoMs = 0L
        _state.value = PlayerState(isVisible = true, trackName = nome, caminho = caminho, speed = _state.value.speed)
    }

    /** Faz [PlayerState.isPlaying] seguir o `playWhenReady` do ExoPlayer (decisão pura em
     *  [reconciliarIsPlaying]). Reinicia o tick quando volta a tocar, se ele tiver parado. */
    private fun reconciliarEstadoPlay() {
        val novo = reconciliarIsPlaying(
            estadoIsPlaying = _state.value.isPlaying,
            playWhenReady = exoPlayer.playWhenReady,
            playbackEnded = exoPlayer.playbackState == Player.STATE_ENDED,
            caminhoVazio = _state.value.caminho.isBlank(),
        ) ?: return
        _state.update { it.copy(isPlaying = novo) }
        PlayerStateHolder.update(_state.value)
        playerNotificationManager.atualizarNotificacao()
        // Antes do primeiro READY o tick ainda não deve rodar (aoFicarPronto o inicia).
        if (novo && !esperaReady.aguardando && tickJob?.isActive != true) iniciarTick()
    }

    /** Executa [bloco] (pause/play do próprio app) marcando que a mudança de playWhenReady é interna. */
    private inline fun emMudancaPlayInterna(bloco: () -> Unit) {
        val anterior = mudancaPlayInterna
        mudancaPlayInterna = true
        try { bloco() } finally { mudancaPlayInterna = anterior }
    }

    /**
     * Pede o foco antes de tocar e devolve se pode tocar. Sem o foco (negado ou adiado), pausa o ExoPlayer: ele
     * pode estar com playWhenReady ligado (ex.: no buffering, ou com o item anterior tocando). Com foco adiado,
     * o onFocusGained retoma quando o foco chegar.
     */
    private fun pedirFocoAntesDeTocar(): Boolean {
        val resposta = respostaDoFoco(audioFocusController.solicitar())
        if (resposta != RespostaDoFoco.TOCAR) {
            emMudancaPlayInterna { exoPlayer.pause() }
            estavaTocandoAntesDoFoco = resposta == RespostaDoFoco.ESPERAR
        }
        return resposta == RespostaDoFoco.TOCAR
    }

    /** Mesmo bookkeeping do mini-player para play/pause vindo de fora: pausa salva progresso e
     *  marca o instante (base do auto-rewind); play aplica o auto-rewind. */
    private fun aplicarBookkeepingPlayPauseExterno(playWhenReady: Boolean) {
        if (playWhenReady) {
            aplicarAutoRewindNoResume()
        } else {
            salvarProgresso()
            // A pausa que o próprio play recusado causa (pedirFocoAntesDeTocar) chega aqui depois do callback, com o
            // estado ainda parado. Não é uma pausa de verdade: não pode trocar a hora da pausa registrada.
            if (_state.value.isPlaying) marcarPausa()
        }
    }

    /** Bookkeeping que precisa da duração real (só confiável em STATE_READY, diferente do
     *  `MediaPlayer.prepare()` síncrono de antes): chapter marks, retomada de progresso, notificação. */
    private fun aoFicarPronto() {
        val caminho = _state.value.caminho
        val duracaoMs = duracaoConhecida()
        val duracaoInt = if (duracaoMs > Int.MAX_VALUE) Int.MAX_VALUE else duracaoMs.toInt()
        prontoJob?.cancel()
        prontoJob = serviceScope.launch {
            val dados = withContext(Dispatchers.IO) {
                DadosProntidao(
                    capitulos = ChapterMarksStore.carregar(applicationContext, caminho),
                    timbre = TimbreAudiobookStore.carregar(applicationContext, caminho),
                    savedProgress = PlaybackProgressStore.load(applicationContext, caminho),
                    pausadoEmMs = PlaybackProgressStore.pausedAtMs(applicationContext, caminho),
                )
            }
            if (_state.value.caminho != caminho) return@launch
            capitulosAtual = dados.capitulos
            ultimoPausadoEmMs = caminho to dados.pausadoEmMs
            aplicarTimbre(dados.timbre)
            // Posição pedida pela UI vale só para o caminho pedido e uma vez; sem ela, a retomada salva de sempre.
            val pedida = posicaoPedida?.takeIf { it.first == caminho }?.second
            posicaoPedida = null
            val posInicial = if (pedida != null) {
                pedida.coerceIn(0L, duracaoInt.coerceAtLeast(0).toLong()).toInt()
            } else {
                com.jonjonesbr.audiobookgen.util.posicaoDeRetomada(
                    dados.savedProgress?.positionMs, duracaoInt, recuoAutoRewindPara(caminho)
                )
            }
            if (posInicial > 0) exoPlayer.seekTo(posInicial.toLong())
            soneca.aoFicarPronto(caminho, posInicial)

            _state.update {
                it.copy(
                    duration = duracaoInt,
                    currentPosition = posInicial,
                    // playWhenReady, não isPlaying: o seekTo da retomada (logo acima) põe o player em
                    // BUFFERING e isPlaying fica false por um instante. Gravar isso deixava o ícone em
                    // "play" com o áudio tocando, na primeira vez que se abria um audiobook já começado.
                    isPlaying = exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_ENDED,
                    temCapitulos = capitulosAtual.isNotEmpty(),
                    capitulos = capitulosAtual
                )
            }
            PlayerStateHolder.update(_state.value)
            // Troca de livro sem pausar: playWhenReady não muda, então o onPlayWhenReadyChanged não grava o livro novo.
            if (exoPlayer.playWhenReady) ultimoAudiobook.gravar(_state.value.caminho, _state.value.trackName)
            monitorarArquivo(caminho)
            playerNotificationManager.iniciarForeground()
            iniciarTick()
        }
    }

    private class DadosProntidao(
        val capitulos: List<CapituloAudio>,
        val timbre: com.jonjonesbr.audiobookgen.player.TimbreVoz,
        val savedProgress: PlaybackProgressStore.Progress?,
        val pausadoEmMs: Long,
    )

    private fun aoTerminar() {
        val caminho = _state.value.caminho
        val duracaoInt = _state.value.duration
        // Marca como concluído (100% na biblioteca) e reinicia do começo na próxima vez.
        persistenciaScope.launch {
            PlaybackProgressStore.save(applicationContext, caminho, duracaoInt, duracaoInt)
            StatsStore.registrarLivroConcluido(applicationContext, caminho)
        }
        concluido = true
        _state.update { it.copy(isPlaying = false, currentPosition = 0) }
        PlayerStateHolder.update(_state.value)
        // Envio fora do tick: zera o cache para o próximo tick não achar que o widget já está certo.
        ultimoWidgetNome = null
        PlayerWidget.atualizarWidget(applicationContext)
        playerNotificationManager.atualizarNotificacao()
        tickJob?.cancel()
        audioFocusController.abandonar()
        // Playback terminou de verdade: sai do estado foreground (perde a isenção de
        // prioridade/bateria) mas mantém a notificação visível e dispensável, igual ao
        // GuidedReadingService faz ao detectar fim de sessão. Sem isso o serviço ficava
        // preso em foreground indefinidamente até o usuário fechar manualmente o player.
        stopForeground(STOP_FOREGROUND_DETACH)
    }

    /** Salva a posição atual para retomada futura (ignora se a faixa já foi concluída). */
    private fun salvarProgresso() {
        if (concluido) return
        val caminho = _state.value.caminho
        if (caminho.isBlank()) return
        val dur = if (exoPlayer.duration > 0) exoPlayer.duration.toInt() else _state.value.duration
        val pos = try { exoPlayer.currentPosition.toInt() } catch (_: Exception) { _state.value.currentPosition }
        persistenciaScope.launch { PlaybackProgressStore.save(applicationContext, caminho, pos, dur) }
    }

    /** Registra o instante da pausa (base para o cálculo de auto-rewind no próximo resume). */
    private fun marcarPausa() {
        if (concluido) return
        val caminho = _state.value.caminho
        if (caminho.isBlank()) return
        ultimoPausadoEmMs = caminho to System.currentTimeMillis()
        persistenciaScope.launch { PlaybackProgressStore.markPaused(applicationContext, caminho) }
    }

    /** Recua a posição atual conforme o tempo pausado, se o auto-rewind estiver ativo. */
    private fun aplicarAutoRewindNoResume() {
        val recuo = recuoAutoRewindPara(_state.value.caminho)
        if (recuo <= 0) return
        val nova = (exoPlayer.currentPosition - recuo).coerceAtLeast(0)
        exoPlayer.seekTo(nova)
        _state.update { it.copy(currentPosition = nova.toInt()) }
    }

    /** Recuo (ms) do auto-rewind para [caminho], com base no tempo desde a última pausa registrada. */
    private fun recuoAutoRewindPara(caminho: String): Int {
        val pausadoEm = ultimoPausadoEmMs?.takeIf { it.first == caminho }?.second ?: 0L
        if (pausadoEm <= 0L) return 0
        return calcularRecuoAutoRewind(appPrefs.autoRewindMode, System.currentTimeMillis() - pausadoEm)
    }

    private fun pararInterno() {
        salvarProgresso()
        if (exoPlayer.isPlaying) marcarPausa()
        tickJob?.cancel()
        prontoJob?.cancel()
        autorJob?.cancel()
        fileObserver?.stopWatching()
        fileObserver = null
        try {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        } catch (e: Exception) { Log.w(TAG, "Falha ao parar o ExoPlayer", e) }
        // Sem item carregado, tocar o mesmo arquivo de novo tem de preparar tudo outra vez (posição, capítulos, tick).
        caminhoPreparado = null
        soneca.aoTrocarFaixa(null)
        try {
            audioFocusController.abandonar()
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao liberar o foco de áudio", e)
        }
    }

    private fun iniciarTick() {
        tickJob?.cancel()
        tickJob = serviceScope.launch {
            var ultimoTickMonoMs = SystemClock.elapsedRealtime()
            while (isActive) {
                esperarProximoTick()
                val agoraMonoMs = SystemClock.elapsedRealtime()
                val deltaMs = calcularDeltaEscutaMs(agoraMonoMs, ultimoTickMonoMs)
                ultimoTickMonoMs = agoraMonoMs
                if (_state.value.caminho.isBlank()) break
                if (!exoPlayer.playWhenReady && _state.value.isPlaying) {
                    Log.w(TAG, "ExoPlayer parou inesperadamente. Limpando estado...")
                    _state.update { it.copy(isPlaying = false) }
                    PlayerStateHolder.update(_state.value)
                    playerNotificationManager.atualizarNotificacao()
                    tickJob?.cancel()
                    audioFocusController.abandonar()
                    break
                }
                if (!arrastandoSeek) {
                    val updated = _state.value.copy(currentPosition = exoPlayer.currentPosition.toInt())
                    _state.value = updated
                    PlayerStateHolder.update(updated)
                    if (updated.isPlaying != ultimoWidgetTocando || updated.trackName != ultimoWidgetNome) {
                        ultimoWidgetTocando = updated.isPlaying
                        ultimoWidgetNome = updated.trackName
                        PlayerWidget.atualizarWidget(applicationContext)
                    }
                    val agora = System.currentTimeMillis()
                    if (agora - ultimoSalvarProgressoMs >= INTERVALO_SALVAR_PROGRESSO_MS) {
                        salvarProgresso()
                        ultimoSalvarProgressoMs = agora
                    }
                    if (exoPlayer.isPlaying) registrarTickDeEscuta(deltaMs)
                }
            }
        }
    }

    private suspend fun esperarProximoTick() {
        val monitorado = VisibilidadeDoApp.monitorado
        val visivel = VisibilidadeDoApp.appVisivel
        val intervalo = intervaloTickPlayerMs(visivel, monitorado)
        if (!monitorado || visivel) {
            delay(intervalo)
        } else {
            // Em segundo plano acorda a cada 5 s, mas retoma 500 ms assim que uma tela volta.
            withTimeoutOrNull(intervalo) { VisibilidadeDoApp.visivel.first { it } }
        }
    }

    /** Acumula tempo realmente tocando (tick/interação) e credita minuto inteiro nas estatísticas. */
    private fun registrarTickDeEscuta(deltaMs: Long) {
        val minutos = contadorDeEscuta.somar(deltaMs)
        if (minutos > 0) persistenciaScope.launch { StatsStore.registrarMinutosOuvidos(applicationContext, minutos) }
    }

    private fun monitorarArquivo(caminho: String) {
        if (caminho.startsWith("content://")) return
        val arquivo = File(caminho)
        val dir     = arquivo.parentFile?.absolutePath ?: return
        fileObserver = object : FileObserver(dir, DELETE or MOVED_FROM) {
            override fun onEvent(event: Int, path: String?) {
                if (path == arquivo.name) {
                    serviceScope.launch { fecharPlayer() }
                }
            }
        }
        fileObserver?.startWatching()
    }

}
