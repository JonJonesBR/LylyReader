package com.jonjonesbr.audiobookgen.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.jonjonesbr.audiobookgen.service.ReceptorDeInstalacao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Instala o APK de atualização pelo [PackageInstaller] (sessão de instalação), sem passar pela tela de "abrir arquivo".
 *
 * No Android 12+ a sessão pede [PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED]: quando o app atualiza a si
 * mesmo e o sistema aceita, a instalação acontece sem a tela de confirmação; senão o sistema devolve
 * `STATUS_PENDING_USER_ACTION` e o [ReceptorDeInstalacao] abre a confirmação. O resultado chega ao
 * [ReceptorDeInstalacao]; depois de instalada, o `MY_PACKAGE_REPLACED` reabre o app.
 */
object InstaladorDeApk {
    const val ACAO_STATUS = "com.jonjonesbr.audiobookgen.action.STATUS_INSTALACAO"
    /** Caminho do APK da sessão, para o plano B (instalador do sistema) se a sessão falhar depois do commit. */
    const val EXTRA_APK = "com.jonjonesbr.audiobookgen.extra.APK_ATUALIZACAO"
    const val PASTA_ATUALIZACOES = "atualizacoes"
    private const val NOME_NA_SESSAO = "base.apk"
    private const val TIPO_APK = "application/vnd.android.package-archive"

    /** Cria a sessão, copia o APK e pede a instalação. Falhas devolvem [Result.failure] (e a sessão é descartada). */
    suspend fun instalar(context: Context, apk: File): Result<Int> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val instalador = app.packageManager.packageInstaller
        val sessaoId = runCatching { instalador.createSession(parametros(app, apk)) }
            .getOrElse { return@withContext Result.failure(it) }
        runCatching {
            instalador.openSession(sessaoId).use { sessao ->
                sessao.openWrite(NOME_NA_SESSAO, 0L, apk.length()).use { saida ->
                    apk.inputStream().use { it.copyTo(saida) }
                    sessao.fsync(saida)
                }
                AppPrefs(app).atualizacaoIniciadaMs = System.currentTimeMillis()
                sessao.commit(intentDeStatus(app, sessaoId, apk).intentSender)
            }
            sessaoId
        }.onFailure {
            AppPrefs(app).atualizacaoIniciadaMs = 0L
            runCatching { instalador.abandonSession(sessaoId) }
        }
    }

    private fun parametros(context: Context, apk: File): PackageInstaller.SessionParams {
        if (!apk.isFile || apk.length() <= 0L) throw IOException("APK de atualização não encontrado: ${apk.name}")
        return PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
    }

    /** PendingIntent explícito para o receptor interno; mutável porque o sistema preenche o status nos extras. */
    private fun intentDeStatus(context: Context, sessaoId: Int, apk: File): PendingIntent {
        val intent = Intent(context, ReceptorDeInstalacao::class.java)
            .setAction(ACAO_STATUS)
            .setPackage(context.packageName)
            .putExtra(EXTRA_APK, apk.absolutePath)
        val mutavel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, sessaoId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutavel)
    }

    /** Tela "instalar app" do próprio Android para o [apk] (o caminho antigo, usado como plano B). */
    fun intentDoInstaladorDoSistema(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, TIPO_APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** O caminho que voltou no status só vale se for um `.apk` que existe dentro da pasta de atualizações do app. */
    fun apkDaPastaDeAtualizacoes(context: Context, caminho: String?): File? {
        val pasta = File(context.cacheDir, PASTA_ATUALIZACOES).canonicalFile
        val apk = caminho?.let { runCatching { File(it).canonicalFile }.getOrNull() }
        return apk?.takeIf { it.parentFile == pasta && it.name.endsWith(".apk") && it.isFile }
    }
}
