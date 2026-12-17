package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.AtualizacaoAppRepository
import com.jonjonesbr.audiobookgen.data.InstaladorDeApk
import com.jonjonesbr.audiobookgen.domain.InfoAtualizacao
import com.jonjonesbr.audiobookgen.domain.VerificadorDeAtualizacao
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Etapa do download do APK, que vive fora da tela para sobreviver a girar a tela. */
internal sealed class EstadoDoDownload {
    data class Baixando(val versao: String, val pct: Int) : EstadoDoDownload()
    data class Pronto(val apk: File) : EstadoDoDownload()
    object Falhou : EstadoDoDownload()
}

/**
 * Download do APK no escopo do processo: girar a tela recria a activity, mas não cancela o download; a tela
 * nova volta a mostrar o progresso e instala ao terminar. Também guarda o APK que espera a permissão de instalar.
 */
internal object DownloadDaAtualizacao {
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _estado = MutableStateFlow<EstadoDoDownload?>(null)
    val estado: StateFlow<EstadoDoDownload?> get() = _estado
    private var job: Job? = null

    /** APK baixado que espera o usuário liberar "instalar apps desconhecidos" nos Ajustes do Android. */
    @Volatile
    var apkAguardandoPermissao: File? = null

    fun iniciar(context: android.content.Context, info: InfoAtualizacao) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        _estado.value = EstadoDoDownload.Baixando(info.versao, 0)
        job = escopo.launch {
            try {
                val res = AtualizacaoAppRepository.baixarApk(app, info) { pct ->
                    if (_estado.value is EstadoDoDownload.Baixando) {
                        _estado.value = EstadoDoDownload.Baixando(info.versao, pct)
                    }
                }
                _estado.value = res.fold({ EstadoDoDownload.Pronto(it) }, { EstadoDoDownload.Falhou })
            } catch (e: CancellationException) {
                _estado.value = null
                throw e
            }
        }
    }

    fun cancelar() {
        job?.cancel()
        job = null
        _estado.value = null
    }

    /** A tela já tratou o resultado (instalar ou avisar a falha): limpa para não repetir. */
    /** Retorna true só para quem de fato tirou o estado da fila (evita instalar duas vezes). */
    fun consumir(estado: EstadoDoDownload): Boolean = _estado.compareAndSet(estado, null)
}

/**
 * Coordena a verificação de novas versões no GitHub Releases, download do APK e disparo do instalador.
 */
class AtualizacaoAppController(
    private val activity: AppCompatActivity,
    appPrefsFornecido: AppPrefs? = null,
) {
    private val appPrefs: AppPrefs by lazy { appPrefsFornecido ?: AppPrefs(activity) }

    // Todos os diálogos daqui fecham junto com a activity (girar a tela), sem vazar a janela.
    private val dialogos = DialogosAbertos(activity)
    private var dialogoDownload: AlertDialog? = null
    private var barraDownload: ProgressBar? = null
    private var textoDownload: TextView? = null

    private val launcherPermissaoInstalar = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // O APK fica fora da activity: ela pode ter sido recriada enquanto o usuário estava nos Ajustes.
        val apk = DownloadDaAtualizacao.apkAguardandoPermissao ?: return@registerForActivityResult
        DownloadDaAtualizacao.apkAguardandoPermissao = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            instalar(apk)
        } else {
            Toast.makeText(activity, R.string.atualizacao_permissao_negada, Toast.LENGTH_LONG).show()
        }
    }

    init {
        activity.lifecycleScope.launch {
            activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadDaAtualizacao.estado.collect { mostrarEstadoDoDownload(it) }
            }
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
        val aguarde = dialogos.mostrar(
            AlertDialog.Builder(activity)
                .setMessage(R.string.atualizacao_verificando)
                .setCancelable(true)
        )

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
            .setPositiveButton(R.string.atualizacao_baixar_instalar) { _, _ ->
                DownloadDaAtualizacao.iniciar(activity, info)
            }
            .setNegativeButton(R.string.atualizacao_depois, null)
        if (permitirIgnorar) {
            builder.setNeutralButton(R.string.atualizacao_ignorar_versao) { _, _ ->
                appPrefs.versaoAtualizacaoIgnorada = info.versao
            }
        }
        dialogos.mostrar(builder)
    }

    private fun mostrarEstadoDoDownload(estado: EstadoDoDownload?) {
        when (estado) {
            null -> fecharDialogoDownload()
            is EstadoDoDownload.Baixando -> {
                if (dialogoDownload?.isShowing != true) abrirDialogoDownload(estado.versao)
                barraDownload?.progress = estado.pct
                textoDownload?.text = activity.getString(R.string.atualizacao_baixando_pct, estado.pct)
            }
            is EstadoDoDownload.Pronto -> {
                fecharDialogoDownload()
                if (DownloadDaAtualizacao.consumir(estado)) instalarApk(estado.apk)
            }
            EstadoDoDownload.Falhou -> {
                fecharDialogoDownload()
                if (DownloadDaAtualizacao.consumir(estado)) {
                    Toast.makeText(activity, R.string.atualizacao_erro_baixar, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun fecharDialogoDownload() {
        dialogoDownload?.takeIf { it.isShowing }?.dismiss()
        dialogoDownload = null
        barraDownload = null
        textoDownload = null
    }

    private fun abrirDialogoDownload(versao: String) {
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

        barraDownload = barra
        textoDownload = texto
        dialogoDownload = dialogos.mostrar(
            AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.atualizacao_baixando_titulo, versao))
                .setView(container)
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel) { _, _ -> DownloadDaAtualizacao.cancelar() }
        )
    }

    private fun instalarApk(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            DownloadDaAtualizacao.apkAguardandoPermissao = apk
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
        activity.startActivity(InstaladorDeApk.intentDoInstaladorDoSistema(activity, apk))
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
