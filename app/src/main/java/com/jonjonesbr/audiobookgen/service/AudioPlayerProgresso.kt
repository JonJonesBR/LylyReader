package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.ContadorDeEscuta
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.ui.PlayerWidget
import com.jonjonesbr.audiobookgen.util.VisibilidadeDoApp
import com.jonjonesbr.audiobookgen.util.calcularRecuoAutoRewind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun esperarProximoTickPlayer() {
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

/**
 * Agrupa o bookkeeping periódico da sessão de áudio: salvamento de progresso, marcação de pausa
 * para auto-rewind, contagem de minutos ouvidos e atualização coalescida do widget.
 */
internal class RastreadorDeProgressoAudio(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val persistenciaScope: CoroutineScope,
) {
    private val contadorDeEscuta = ContadorDeEscuta { appPrefs.registroDeEstatisticas }
    private var ultimoPausadoEmMs: Pair<String, Long>? = null
    private var ultimoSalvarProgressoMs = 0L
    private var ultimoWidgetTocando: Boolean? = null
    private var ultimoWidgetNome: String? = null

    fun aoTrocarFaixa() {
        contadorDeEscuta.zerar()
        ultimoSalvarProgressoMs = 0L
    }

    fun registrarPausadoEm(caminho: String, pausadoEmMs: Long) {
        ultimoPausadoEmMs = caminho to pausadoEmMs
    }

    fun salvarProgresso(caminho: String, pos: Int, dur: Int) {
        if (caminho.isBlank()) return
        persistenciaScope.launch { PlaybackProgressStore.save(context, caminho, pos, dur) }
    }

    fun salvarProgressoSeDevido(caminho: String, pos: Int, dur: Int) {
        val agora = System.currentTimeMillis()
        if (agora - ultimoSalvarProgressoMs >= INTERVALO_SALVAR_PROGRESSO_MS) {
            salvarProgresso(caminho, pos, dur)
            ultimoSalvarProgressoMs = agora
        }
    }

    fun marcarPausa(caminho: String) {
        if (caminho.isBlank()) return
        ultimoPausadoEmMs = caminho to System.currentTimeMillis()
        persistenciaScope.launch { PlaybackProgressStore.markPaused(context, caminho) }
    }

    fun recuoAutoRewindPara(caminho: String): Int {
        val pausadoEm = ultimoPausadoEmMs?.takeIf { it.first == caminho }?.second ?: 0L
        if (pausadoEm <= 0L) return 0
        return calcularRecuoAutoRewind(appPrefs.autoRewindMode, System.currentTimeMillis() - pausadoEm)
    }

    fun registrarTickDeEscuta(deltaMs: Long) {
        val minutos = contadorDeEscuta.somar(deltaMs)
        if (minutos > 0) persistenciaScope.launch { StatsStore.registrarMinutosOuvidos(context, minutos) }
    }

    fun atualizarWidgetSeMudou(estado: PlayerState) {
        if (estado.isPlaying != ultimoWidgetTocando || estado.trackName != ultimoWidgetNome) {
            ultimoWidgetTocando = estado.isPlaying
            ultimoWidgetNome = estado.trackName
            PlayerWidget.atualizarWidget(context)
        }
    }

    fun invalidarCacheWidget() {
        ultimoWidgetNome = null
    }

    private companion object {
        const val INTERVALO_SALVAR_PROGRESSO_MS = 5_000L
    }
}
