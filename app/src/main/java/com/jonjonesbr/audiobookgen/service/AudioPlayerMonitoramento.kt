package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.os.FileObserver
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.TextosDeNotificacao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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

/**
 * Cache de autor do livro vinculado e artista ID3 para a notificação do [AudioPlayerService],
 * calculado uma vez por faixa fora da thread principal.
 */
internal class CacheAutorNotificacao(
    private val context: Context,
    private val scope: CoroutineScope,
    private val caminhoAtual: () -> String,
    private val aoAtualizarAutor: () -> Unit,
) {
    private var autorJob: Job? = null
    @Volatile private var autorDoLivroCache: Pair<String, String?>? = null
    @Volatile private var artistaDaEtiqueta: Pair<String, String?>? = null

    fun autorDoLivro(caminho: String): String? {
        autorDoLivroCache?.takeIf { it.first == caminho }?.let { return it.second }
        autorDoLivroCache = caminho to null
        autorJob?.cancel()
        autorJob = scope.launch {
            val autor = withContext(Dispatchers.IO) {
                runCatching {
                    LinkedBookStore.textoVinculado(context, caminho)
                        ?.let { BibliotecaStore.autorPorCaminho(context, it) }
                }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (autorDoLivroCache?.first == caminho) {
                autorDoLivroCache = caminho to autor
                if (caminhoAtual() == caminho && autor != null) {
                    aoAtualizarAutor()
                }
            }
        }
        return null
    }

    /** Autor mostrado na notificação da faixa atual (livro vinculado, senão a etiqueta do MP3). Null sem faixa. */
    fun autorParaNotificacao(): String? {
        val caminho = caminhoAtual()
        if (caminho.isBlank()) return null
        val etiqueta = artistaDaEtiqueta?.takeIf { it.first == caminho }?.second
        return TextosDeNotificacao.autorNoPlayer(autorDoLivro(caminho), etiqueta)
    }

    fun registrarArtistaDaEtiqueta(caminho: String, artista: String?) {
        artistaDaEtiqueta = caminho to artista
    }

    fun limpar(invalidarCacheLivro: Boolean = false) {
        autorJob?.cancel()
        if (invalidarCacheLivro) autorDoLivroCache = null
    }
}

/** Observa exclusão/remoção do arquivo de áudio em reprodução para encerrar o player de forma limpa. */
internal class MonitorDeArquivoAudiobook(
    private val scope: CoroutineScope,
    private val aoArquivoRemovido: () -> Unit,
) {
    private var fileObserver: FileObserver? = null

    @Suppress("DEPRECATION") // FileObserver(String, Int) mantido para minSdk 26
    fun monitorar(caminho: String) {
        parar()
        if (caminho.startsWith("content://")) return
        val arquivo = File(caminho)
        val dir = arquivo.parentFile?.absolutePath ?: return
        fileObserver = object : FileObserver(dir, DELETE or MOVED_FROM) {
            override fun onEvent(event: Int, path: String?) {
                if (path == arquivo.name) {
                    scope.launch { aoArquivoRemovido() }
                }
            }
        }
        fileObserver?.startWatching()
    }

    fun parar() {
        fileObserver?.stopWatching()
        fileObserver = null
    }
}
