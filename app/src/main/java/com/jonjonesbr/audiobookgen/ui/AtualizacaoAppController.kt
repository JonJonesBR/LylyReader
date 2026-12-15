package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.AtualizacaoAppRepository
import com.jonjonesbr.audiobookgen.data.InstaladorDeApk
import com.jonjonesbr.audiobookgen.domain.InfoAtualizacao
import com.jonjonesbr.audiobookgen.domain.VerificadorDeAtualizacao
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordena a verificação de novas versões no GitHub Releases, download do APK e disparo do instalador.
 */
class AtualizacaoAppController(
    private val activity: AppCompatActivity,
    appPrefsFornecido: AppPrefs? = null,
) {
    private val appPrefs: AppPrefs by lazy { appPrefsFornecido ?: AppPrefs(activity) }
    private var apkPendente: File? = null
    private var downloadJob: Job? = null

    private val launcherPermissaoInstalar = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apk = apkPendente ?: return@registerForActivityResult
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            apkPendente = null
            instalar(apk)
        } else {
            apkPendente = null
            Toast.makeText(activity, R.string.atualizacao_permissao_negada, Toast.LENGTH_LONG).show()
        }
    }

    private fun versaoInstalada(): String = runCatching {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    }.getOrNull().orEmpty().ifEmpty { "0.0.0" }

    /**
     * Checagem silenciosa ao abrir o app, na frequência escolhida em Ajustes (padrão: a cada 2 dias; "toda vez que
     * abrir" checa uma vez por abertura). Só com rede; havendo versão nova, mostra o aviso com o botão Atualizar.
     */
    fun verificarAutomaticamente() {
        val podeVerificar = VerificadorDeAtualizacao.deveVerificarAutomaticamente(
            appPrefs.frequenciaAtualizacao,
            appPrefs.ultimaChecagemAtualizacaoMs,
            System.currentTimeMillis(),
            verificouNestaAbertura,
        ) && NetworkStatus.isOnline(activity)
        if (!podeVerificar) return
        verificouNestaAbertura = true

        activity.lifecycleScope.launch {
            val info = AtualizacaoAppRepository.buscarUltimaRelease().getOrNull() ?: return@launch
            appPrefs.ultimaChecagemAtualizacaoMs = System.currentTimeMillis()
            if (VerificadorDeAtualizacao.deveAvisarUsuario(
                    versaoInstalada(),
                    info,
                    appPrefs.versaoAtualizacaoIgnorada,
                )
            ) {
                mostrarDialogoAtualizacao(info, permitirIgnorar = true)
            }
        }
    }

    /** Checagem sob demanda: botão de atualizar na tela inicial e "Procurar atualizações" em Ajustes › Sobre. */
    fun verificarManualmente() {
        if (!NetworkStatus.isOnline(activity)) {
            Toast.makeText(activity, R.string.erro_tts_sem_conexao, Toast.LENGTH_SHORT).show()
            return
        }
        val aguarde = AlertDialog.Builder(activity)
            .setMessage(R.string.atualizacao_verificando)
            .setCancelable(true)
            .create()
        aguarde.show()

        activity.lifecycleScope.launch {
            val resultado = AtualizacaoAppRepository.buscarUltimaRelease()
            if (activity.isFinishing || activity.isDestroyed) return@launch
            aguarde.dismiss()

            resultado.onFailure {
                Toast.makeText(activity, R.string.atualizacao_erro_verificar, Toast.LENGTH_SHORT).show()
            }.onSuccess { info ->
                appPrefs.ultimaChecagemAtualizacaoMs = System.currentTimeMillis()
                val temNova = info != null &&
                    VerificadorDeAtualizacao.compararVersoes(versaoInstalada(), info.versao) < 0
                if (temNova) {
                    mostrarDialogoAtualizacao(info, permitirIgnorar = false)
                } else {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.atualizacao_ja_atualizado, versaoInstalada()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun mostrarDialogoAtualizacao(info: InfoAtualizacao, permitirIgnorar: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val corpo = buildString {
            append(activity.getString(R.string.atualizacao_disponivel_msg, info.versao, versaoInstalada()))
            if (info.notas.isNotBlank()) {
                append("\n\n")
                append(info.notas.take(MAX_NOTAS_CHARS))
            }
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle(R.string.atualizacao_disponivel_titulo)
            .setMessage(corpo)
            .setPositiveButton(R.string.atualizacao_baixar_instalar) { _, _ -> iniciarDownload(info) }
            .setNegativeButton(R.string.atualizacao_depois, null)
        if (permitirIgnorar) {
            builder.setNeutralButton(R.string.atualizacao_ignorar_versao) { _, _ ->
                appPrefs.versaoAtualizacaoIgnorada = info.versao
            }
        }
        builder.show()
    }

    private fun iniciarDownload(info: InfoAtualizacao) {
        val dp = activity.resources.displayMetrics.density
        val pad = (PAD_DP * dp).toInt()
        val barra = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = PROGRESSO_MAX
            progress = 0
        }
        val texto = TextView(activity).apply {
            text = activity.getString(R.string.atualizacao_baixando_pct, 0)
            setPadding(0, 0, 0, (ESPACO_DP * dp).toInt())
        }
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(texto)
            addView(barra)
        }

        val dialogo = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.atualizacao_baixando_titulo, info.versao))
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                downloadJob?.cancel()
            }
            .create()
        dialogo.show()

        downloadJob = activity.lifecycleScope.launch {
            try {
                val res = AtualizacaoAppRepository.baixarApk(activity, info) { pct ->
                    activity.runOnUiThread {
                        if (barra.visibility == View.VISIBLE) {
                            barra.progress = pct
                            texto.text = activity.getString(R.string.atualizacao_baixando_pct, pct)
                        }
                    }
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                dialogo.dismiss()
                res.onSuccess { apk ->
                    instalarApk(apk)
                }.onFailure {
                    Toast.makeText(activity, R.string.atualizacao_erro_baixar, Toast.LENGTH_LONG).show()
                }
            } catch (_: CancellationException) {
                if (!activity.isFinishing && !activity.isDestroyed) dialogo.dismiss()
            }
        }
    }

    private fun instalarApk(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            apkPendente = apk
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            launcherPermissaoInstalar.launch(intent)
            return
        }
        instalar(apk)
    }

    /** Instala pela sessão do PackageInstaller (o app reabre sozinho); se falhar, usa o instalador do sistema. */
    private fun instalar(apk: File) {
        Toast.makeText(activity, R.string.atualizacao_instalando, Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            InstaladorDeApk.instalar(activity, apk).onFailure {
                if (!activity.isFinishing && !activity.isDestroyed) abrirInstaladorDoSistema(apk)
            }
        }
    }

    private fun abrirInstaladorDoSistema(apk: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private companion object {
        /** "Toda vez que abrir o app": vale uma checagem por processo, não a cada volta para a tela inicial. */
        @Volatile
        var verificouNestaAbertura = false

        const val MAX_NOTAS_CHARS = 800
        const val PROGRESSO_MAX = 100
        const val PAD_DP = 20
        const val ESPACO_DP = 8
    }
}
