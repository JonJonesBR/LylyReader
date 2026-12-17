package com.jonjonesbr.audiobookgen.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.InstaladorDeApk

/** O que fazer com o status que o [PackageInstaller] devolve para a sessão de atualização. */
enum class DesfechoDaInstalacao {
    /** O sistema quer a confirmação do usuário: abrir a tela que veio no `EXTRA_INTENT`. */
    PEDIR_CONFIRMACAO,

    /** Instalada (em geral o processo antigo já foi encerrado antes de este status chegar). */
    CONCLUIDA,

    /** O usuário recusou na tela do sistema. */
    CANCELADA,

    /** Qualquer outra falha (arquivo inválido, assinatura diferente, pouco espaço...). */
    FALHOU;

    companion object {
        fun doStatus(status: Int): DesfechoDaInstalacao = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> PEDIR_CONFIRMACAO
            PackageInstaller.STATUS_SUCCESS -> CONCLUIDA
            PackageInstaller.STATUS_FAILURE_ABORTED -> CANCELADA
            else -> FALHOU
        }
    }
}

/**
 * Recebe o resultado da sessão criada por [InstaladorDeApk]. Não é exportado: só o sistema, pelo PendingIntent
 * explícito do próprio app, chega aqui.
 */
class ReceptorDeInstalacao : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != InstaladorDeApk.ACAO_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (DesfechoDaInstalacao.doStatus(status)) {
            DesfechoDaInstalacao.PEDIR_CONFIRMACAO -> pedirConfirmacao(context, intent)
            DesfechoDaInstalacao.CONCLUIDA -> Unit
            DesfechoDaInstalacao.CANCELADA -> AppPrefs(context).atualizacaoIniciadaMs = 0L
            DesfechoDaInstalacao.FALHOU -> {
                // A marca de "atualização iniciada" fica: o plano B (instalador do sistema) ainda pode instalar, e o
                // aviso de "app atualizado" depende dela. usarInstaladorDoSistema zera se não houver plano B.
                val mensagem = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "Atualização não instalada: status $status, $mensagem")
                usarInstaladorDoSistema(context, intent)
            }
        }
    }

    /** Confirmação pedida pelo sistema: abre na hora com o app à vista; em segundo plano, vira notificação. */
    private fun pedirConfirmacao(context: Context, intent: Intent) {
        val confirmar = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        if (confirmar == null) {
            usarInstaladorDoSistema(context, intent)
        } else {
            continuar(context, confirmar)
        }
    }

    /** Plano B quando a sessão falha depois do commit: o instalador do próprio Android com o mesmo APK. */
    private fun usarInstaladorDoSistema(context: Context, intent: Intent) {
        val apk = InstaladorDeApk.apkDaPastaDeAtualizacoes(context, intent.getStringExtra(InstaladorDeApk.EXTRA_APK))
        val instalador = apk?.let {
            runCatching { InstaladorDeApk.intentDoInstaladorDoSistema(context, it) }.getOrNull()
        }
        if (instalador == null) {
            AppPrefs(context).atualizacaoIniciadaMs = 0L
            Toast.makeText(context, R.string.atualizacao_erro_instalar, Toast.LENGTH_LONG).show()
        } else {
            continuar(context, instalador)
        }
    }

    private fun continuar(context: Context, abrir: Intent) {
        AvisosDeAtualizacao.abrirOuNotificar(
            context,
            abrir,
            AvisosDeAtualizacao.ID_CONTINUAR,
            context.getString(R.string.atualizacao_continuar_titulo),
            context.getString(R.string.atualizacao_continuar_texto),
        )
    }

    private companion object {
        const val TAG = "ReceptorDeInstalacao"
    }
}
