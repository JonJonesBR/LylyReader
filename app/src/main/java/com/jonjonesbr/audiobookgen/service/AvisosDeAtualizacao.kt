package com.jonjonesbr.audiobookgen.service

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jonjonesbr.audiobookgen.R

/**
 * Abre telas da atualização (confirmação do sistema, instalador, o app de novo) ou, quando o Android não deixa abrir
 * vindo de segundo plano, deixa uma notificação que abre a mesma tela com um toque.
 */
object AvisosDeAtualizacao {
    const val ID_ATUALIZADO = 1013
    const val ID_CONTINUAR = 1014
    private const val CANAL = "atualizacoes_app"

    /** O app está à vista? Trocável nos testes. */
    internal var emPrimeiroPlano: () -> Boolean = {
        val estado = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(estado)
        estado.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /**
     * Com o app à vista, abre [abrir] na hora; em segundo plano (onde o Android barra a abertura sem avisar), deixa a
     * notificação [idNotificacao] que abre a mesma tela.
     */
    fun abrirOuNotificar(context: Context, abrir: Intent, idNotificacao: Int, titulo: String, texto: String) {
        abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val abriu = emPrimeiroPlano() && runCatching { context.startActivity(abrir) }.isSuccess
        if (!abriu) notificar(context, idNotificacao, titulo, texto, abrir)
    }

    fun notificar(context: Context, id: Int, titulo: String, texto: String, abrir: Intent) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val gerenciador = context.getSystemService(NotificationManager::class.java)
        val nomeDoCanal = context.getString(R.string.atualizacao_canal)
        gerenciador.createNotificationChannel(
            NotificationChannel(CANAL, nomeDoCanal, NotificationManager.IMPORTANCE_DEFAULT)
        )
        val toque = PendingIntent.getActivity(
            context,
            id,
            abrir,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notificacao = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_stat_lyly)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setContentIntent(toque)
            .setAutoCancel(true)
            .build()
        gerenciador.notify(id, notificacao)
    }

    fun cancelar(context: Context, id: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id)
    }
}
