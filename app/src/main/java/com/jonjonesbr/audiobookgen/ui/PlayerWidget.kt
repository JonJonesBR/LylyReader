package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import com.jonjonesbr.audiobookgen.service.PlayerNotificationManager
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder

private data class EstadoWidget(
    val nome: String,
    val tocando: Boolean,
    val modoGuiada: Boolean,
    val caminho: String
)

class PlayerWidget : AppWidgetProvider() {

    companion object {
        // Códigos de PendingIntent distintos dos REQ_* da notificação (PlayerNotificationManager,
        // 1-5) — mesmo target (AudioPlayerService) e mesma action, mas melhor não compartilhar o
        // código de requisição entre os dois (cancelar um não deve afetar o outro).
        private const val REQ_WIDGET_PLAY_PAUSE = 12
        private const val REQ_WIDGET_RECUAR = 10
        private const val REQ_WIDGET_AVANCAR = 11
        private const val REQ_WIDGET_GUIDED_PLAY_PAUSE = 13
        private const val REQ_WIDGET_GUIDED_PREV = 14
        private const val REQ_WIDGET_GUIDED_NEXT = 15

        fun atualizarWidget(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, PlayerWidget::class.java)
            )
            if (ids.isNotEmpty()) {
                val intent = Intent(context, PlayerWidget::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }
    }

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            manager.updateAppWidget(id, construirViews(context))
        }
    }

    internal fun construirViews(
        context: Context,
        criarPendingServico: (Context, Int, Intent, Int) -> PendingIntent = PendingIntent::getForegroundService,
        criarPendingAbrir: (Context, Int, Intent, Int) -> PendingIntent = PendingIntent::getActivity
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_player)
        val estado = estadoAtual(context)
        val nome = estado.nome
        val tocando = estado.tocando

        views.setTextViewText(R.id.widgetTvNome, nome.ifBlank { context.getString(R.string.app_name) })
        views.setTextViewText(
            R.id.widgetTvEstado,
            when {
                nome.isBlank() -> context.getString(R.string.widget_toque_para_abrir)
                tocando        -> context.getString(R.string.widget_reproduzindo)
                else           -> context.getString(R.string.widget_pausado)
            }
        )

        views.setImageViewResource(
            R.id.widgetBtnPlayPause,
            if (tocando) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        views.setInt(R.id.widgetBtnPlayPause, "setColorFilter", Color.WHITE)

        val openPi = criarPendingAbrir(
            context, 1, criarIntentAbrir(context, estado),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widgetTvNome, openPi)
        views.setOnClickPendingIntent(R.id.widgetTvEstado, openPi)

        // Navegação e Play/Pause: usam PendingIntent.getForegroundService (API 26+ recusa getService
        // em segundo plano) e roteiam para GuidedReadingService quando a leitura guiada está ativa.
        val temFaixaCarregada = nome.isNotBlank()
        val visibilidadeNav = if (temFaixaCarregada) View.VISIBLE else View.GONE
        views.setViewVisibility(R.id.widgetBtnCapituloAnterior, visibilidadeNav)
        views.setViewVisibility(R.id.widgetBtnProximoCapitulo, visibilidadeNav)

        fun pendingAcao(acaoGuiada: String, acaoPlayer: String, reqGuiada: Int, reqPlayer: Int): PendingIntent {
            val req = if (estado.modoGuiada) reqGuiada else reqPlayer
            return criarPendingServico(
                context, req, criarIntentAcao(context, estado, acaoGuiada, acaoPlayer),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val togglePi = if (temFaixaCarregada) {
            pendingAcao(
                GuidedReadingService.ACTION_PLAY_PAUSE, PlayerNotificationManager.ACTION_PLAY_PAUSE,
                REQ_WIDGET_GUIDED_PLAY_PAUSE, REQ_WIDGET_PLAY_PAUSE
            )
        } else {
            openPi
        }
        views.setOnClickPendingIntent(R.id.widgetBtnPlayPause, togglePi)

        if (temFaixaCarregada) {
            views.setOnClickPendingIntent(
                R.id.widgetBtnCapituloAnterior,
                pendingAcao(
                    GuidedReadingService.ACTION_PREV, PlayerNotificationManager.ACTION_RECUAR,
                    REQ_WIDGET_GUIDED_PREV, REQ_WIDGET_RECUAR
                )
            )
            views.setOnClickPendingIntent(
                R.id.widgetBtnProximoCapitulo,
                pendingAcao(
                    GuidedReadingService.ACTION_NEXT, PlayerNotificationManager.ACTION_AVANCAR,
                    REQ_WIDGET_GUIDED_NEXT, REQ_WIDGET_AVANCAR
                )
            )
        }

        return views
    }

    private fun estadoAtual(context: Context): EstadoWidget {
        val estadoGuiada = GuidedPlaybackBridge.activeState.value?.takeIf { it.index >= 0 }
            ?: GuidedPlaybackBridge.manager?.state?.value?.takeIf { it.index >= 0 }
        return if (estadoGuiada != null) {
            EstadoWidget(
                nome = GuidedPlaybackBridge.trackName(context.getString(R.string.btn_leitura_guiada)),
                tocando = estadoGuiada.isPlaying,
                modoGuiada = true,
                caminho = GuidedPlaybackBridge.caminhoArquivo
            )
        } else {
            val estadoPlayer = PlayerStateHolder.state.value
            EstadoWidget(
                nome = estadoPlayer.trackName,
                tocando = estadoPlayer.isPlaying,
                modoGuiada = false,
                caminho = estadoPlayer.caminho
            )
        }
    }

    private fun criarIntentAbrir(context: Context, estado: EstadoWidget): Intent =
        if (estado.modoGuiada && estado.caminho.isNotBlank()) {
            Intent(context, ReaderActivity::class.java).apply {
                putExtra(ReaderActivity.EXTRA_CAMINHO, estado.caminho)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        } else {
            Intent(context, MeusLivrosActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        }

    private fun criarIntentAcao(
        context: Context,
        estado: EstadoWidget,
        acaoGuiada: String,
        acaoPlayer: String
    ): Intent = if (estado.modoGuiada) {
        Intent(context, GuidedReadingService::class.java).apply { action = acaoGuiada }
    } else {
        Intent(context, AudioPlayerService::class.java).apply {
            action = acaoPlayer
            if (estado.caminho.isNotBlank()) {
                putExtra(AudioPlayerService.EXTRA_CAMINHO, estado.caminho)
                putExtra(AudioPlayerService.EXTRA_NOME, estado.nome)
            }
        }
    }
}
