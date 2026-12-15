package com.jonjonesbr.audiobookgen.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.InstaladorDeApk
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
        File(context.cacheDir, InstaladorDeApk.PASTA_ATUALIZACOES).listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun avisarAtualizado(context: Context, abrir: Intent) {
        val versao = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
        AvisosDeAtualizacao.notificar(
            context,
            NOTIF_ID,
            context.getString(R.string.atualizacao_concluida_titulo),
            context.getString(R.string.atualizacao_concluida_texto, versao),
            abrir,
        )
    }

    companion object {
        const val NOTIF_ID = AvisosDeAtualizacao.ID_ATUALIZADO
        private const val TAG = "ReceptorAppAtualizado"

        /** Tira os avisos da atualização ("atualizado, toque para abrir" e "continuar") quando o app já está aberto. */
        fun limparAviso(context: Context) {
            AvisosDeAtualizacao.cancelar(context, AvisosDeAtualizacao.ID_ATUALIZADO)
            AvisosDeAtualizacao.cancelar(context, AvisosDeAtualizacao.ID_CONTINUAR)
        }
    }
}
