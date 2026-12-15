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
                AppPrefs(context).atualizacaoIniciadaMs = 0L
                val mensagem = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "Atualização não instalada: status $status, $mensagem")
                Toast.makeText(context, R.string.atualizacao_erro_instalar, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun pedirConfirmacao(context: Context, intent: Intent) {
        val confirmar = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        if (confirmar == null) {
            AppPrefs(context).atualizacaoIniciadaMs = 0L
            Toast.makeText(context, R.string.atualizacao_erro_instalar, Toast.LENGTH_LONG).show()
        } else {
            confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(confirmar) }
                .onFailure { Log.w(TAG, "Não abriu a confirmação de instalação", it) }
        }
    }

    private companion object {
        const val TAG = "ReceptorDeInstalacao"
    }
}
