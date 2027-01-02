package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.AudiobookLibraryUseCase
import com.jonjonesbr.audiobookgen.domain.CapituloAudio
import com.jonjonesbr.audiobookgen.domain.Retomada
import com.jonjonesbr.audiobookgen.player.TimbreVoz
import com.jonjonesbr.audiobookgen.ui.AudiobookItem
import com.jonjonesbr.audiobookgen.util.caminhoPermitido
import com.jonjonesbr.audiobookgen.util.ehUriSafDoApp
import com.jonjonesbr.audiobookgen.util.podeNavegar
import com.jonjonesbr.audiobookgen.util.uriSafPermitidaNoAparelho
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

internal class DadosProntidao(
    val capitulos: List<CapituloAudio>,
    val timbre: TimbreVoz,
    val savedProgress: PlaybackProgressStore.Progress?,
    val pausadoEmMs: Long,
)

/**
 * Envolve o ExoPlayer real só pra fazer os comandos de skip (Bluetooth/wearables/Android
 * Auto — "próximo"/"anterior") navegarem por CAPÍTULO em vez de trocar item de playlist.
 */
@OptIn(UnstableApi::class)
internal class ChapterAwarePlayer(
    player: Player,
    private val onProximo: () -> Unit,
    private val onAnterior: () -> Unit,
    private val onPausaDoUsuario: () -> Unit,
) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .build()

    override fun isCommandAvailable(command: Int): Boolean =
        command == Player.COMMAND_SEEK_TO_NEXT ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS ||
            super.isCommandAvailable(command)

    override fun seekToNext() = onProximo()
    override fun seekToPrevious() = onAnterior()

    // Pausa da pessoa (fone, relógio, Android Auto, tela de bloqueio) com o foco adiado: o ExoPlayer já está
    // pausado pelo app, então o onPlayWhenReadyChanged não roda. Sem zerar a flag, o onFocusGained tocaria
    // sozinho, contra a pausa dela.
    override fun pause() {
        onPausaDoUsuario()
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReady) onPausaDoUsuario()
        super.setPlayWhenReady(playWhenReady)
    }
}

/**
 * Cache de biblioteca, validação de caminhos permitidos e callbacks do Android Auto
 * extraídos de [AudioPlayerService].
 */
@OptIn(UnstableApi::class)
internal class AudioPlayerBiblioteca(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "AudioPlayerBiblioteca"
        private const val MEDIA_ROOT_ID = "root"
        private const val VALIDADE_CACHE_BIBLIOTECA_MS = 60_000L
    }

    private class BibliotecaCacheada(
        val itens: List<AudiobookItem>,
        val ids: Set<String>,
        val geradaEmMs: Long,
    )

    @Volatile private var bibliotecaCacheada: BibliotecaCacheada? = null
    @Volatile private var geracaoCache = 0

    fun uriPara(caminho: String): Uri =
        Uri.parse(caminho).let { if (it.scheme == null) Uri.fromFile(File(caminho)) else it }

    fun caminhoAceitoParaTocar(caminho: String): Boolean {
        val uri = Uri.parse(caminho)
        return when (uri.scheme) {
            "content" -> caminhoContentAceito(caminho, uri)
            null -> caminhoArquivoAceito(caminho)
            "file" -> uri.path?.let(::caminhoArquivoAceito) ?: false
            else -> false
        }
    }

    private fun caminhoContentAceito(caminho: String, uri: Uri): Boolean {
        val pastaDestino = appPrefs.pastaDestino?.let { Uri.parse(it) }
        return when {
            LinkedBookStore.textoVinculado(context, caminho) != null -> true
            ehUriSafDoApp(uri, pastaDestino) -> uriSafPermitidaNoAparelho(context.contentResolver, uri)
            else -> caminhoPermitido(caminho, listOf("content://media"))
        }
    }

    private fun caminhoArquivoAceito(caminhoArquivo: String): Boolean {
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return try {
            val raizesArquivo = listOf(context.filesDir, downloads).map { it.canonicalPath }
            caminhoPermitido(File(caminhoArquivo).canonicalPath, raizesArquivo)
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Caminho não canonicalizável recusado: ${e.message}")
            false
        }
    }

    fun criarCallback(
        obterRetomada: () -> Retomada?,
        montarItem: (caminho: String, nome: String) -> MediaItem,
        encerrarSemMidia: () -> Unit,
    ): MediaLibraryService.MediaLibrarySession.Callback =
        CallbackBiblioteca(obterRetomada, montarItem, encerrarSemMidia)

    private inner class CallbackBiblioteca(
        private val obterRetomada: () -> Retomada?,
        private val montarItem: (caminho: String, nome: String) -> MediaItem,
        private val encerrarSemMidia: () -> Unit,
    ) : MediaLibraryService.MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            invalidarBibliotecaCacheada()
            val root = MediaItem.Builder()
                .setMediaId(MEDIA_ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(context.getString(R.string.app_name))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = when {
            parentId != MEDIA_ROOT_ID ->
                Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            !controladorPodeNavegar(browser) ->
                Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
            else -> SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>().also { future ->
                scope.launch {
                    val itens = obterBiblioteca().itens.map { it.paraMediaItem() }
                    future.set(LibraryResult.ofItemList(ImmutableList.copyOf(itens), params))
                }
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> = if (!controladorPodeNavegar(controller)) {
            Futures.immediateFuture(emptyList())
        } else {
            SettableFuture.create<List<MediaItem>>().also { future ->
                scope.launch {
                    var biblioteca = obterBiblioteca()
                    if (mediaItems.any { it.mediaId !in biblioteca.ids }) {
                        invalidarBibliotecaCacheada()
                        biblioteca = obterBiblioteca()
                    }
                    val resolvidos = mediaItems
                        .filter { it.mediaId in biblioteca.ids }
                        .map { item -> item.buildUpon().setUri(uriPara(item.mediaId)).build() }
                    future.set(resolvidos)
                }
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val retomada = obterRetomada()
            return if (retomada == null) {
                encerrarSemMidia()
                Futures.immediateFailedFuture(IllegalStateException("Nada para retomar"))
            } else {
                val itens = listOf(montarItem(retomada.caminho, retomada.nome))
                Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(itens, 0, retomada.posicaoMs)
                )
            }
        }
    }

    private fun controladorPodeNavegar(controlador: MediaSession.ControllerInfo): Boolean =
        podeNavegar(controlador.packageName, controlador.uid, Process.myUid(), controlador.isTrusted)

    private fun AudiobookItem.idNaBiblioteca(): String = caminho ?: uri.toString()

    private fun AudiobookItem.paraMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(idNaBiblioteca())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(nome).setIsBrowsable(false).setIsPlayable(true).build()
            )
            .build()

    private suspend fun obterBiblioteca(): BibliotecaCacheada {
        val atual = bibliotecaCacheada
        if (atual != null && System.currentTimeMillis() - atual.geradaEmMs < VALIDADE_CACHE_BIBLIOTECA_MS) {
            return atual
        }
        val geracao = geracaoCache
        val itens = AudiobookLibraryUseCase.listar(context)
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
}
