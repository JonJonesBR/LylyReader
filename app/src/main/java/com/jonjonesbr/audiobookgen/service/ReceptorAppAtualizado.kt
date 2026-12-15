package com.jonjonesbr.audiobookgen.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.VerificadorDeAtualizacao
import java.io.File

/**
 * Roda na versão nova logo depois da atualização (`MY_PACKAGE_REPLACED`). Se a atualização foi pedida pelo próprio
 * app há pouco, abre o app de novo e deixa uma notificação "toque para abrir" (o Android pode barrar a abertura
 * vinda de segundo plano; a notificação é o caminho garantido e some quando o app abre). Também apaga o APK baixado.
 */
class ReceptorAppAtualizado : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = AppPrefs(context)
        val pedidaPeloApp = VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(
            prefs.atualizacaoIniciadaMs,
            System.currentTimeMillis(),
        )
        prefs.atualizacaoIniciadaMs = 0L
        apagarApksBaixados(context)
        val abrir = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (pedidaPeloApp && abrir != null) {
            abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            avisarAtualizado(context, abrir)
            runCatching { context.startActivity(abrir) }
                .onFailure { Log.i(TAG, "O sistema não deixou reabrir sozinho; fica a notificação", it) }
        }
    }

    private fun apagarApksBaixados(context: Context) {
        File(context.cacheDir, PASTA_ATUALIZACOES).listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun avisarAtualizado(context: Context, abrir: Intent) {
        val gerenciador = NotificationManagerCompat.from(context)
        if (!gerenciador.areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CANAL,
                context.getString(R.string.atualizacao_canal),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        val versao = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
        val toque = PendingIntent.getActivity(
            context,
            0,
            abrir,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notificacao = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_stat_lyly)
            .setContentTitle(context.getString(R.string.atualizacao_concluida_titulo))
            .setContentText(context.getString(R.string.atualizacao_concluida_texto, versao))
            .setContentIntent(toque)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notificacao)
    }

    companion object {
        const val NOTIF_ID = 1013
        private const val CANAL = "atualizacoes_app"
        private const val PASTA_ATUALIZACOES = "atualizacoes"
        private const val TAG = "ReceptorAppAtualizado"

        /** Tira a notificação "atualizado, toque para abrir" quando o app já está aberto. */
        fun limparAviso(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        }
    }
}
