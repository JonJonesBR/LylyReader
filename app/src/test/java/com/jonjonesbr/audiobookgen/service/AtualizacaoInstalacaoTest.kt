package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.InstaladorDeApk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Atualização instalada pelo próprio app: resultado da sessão do PackageInstaller (pedir confirmação, falha) e
 * reabertura depois do `MY_PACKAGE_REPLACED`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AtualizacaoInstalacaoTest {

    private val contexto: Application = ApplicationProvider.getApplicationContext()
    private val primeiroPlanoOriginal = AvisosDeAtualizacao.emPrimeiroPlano

    @Before
    fun appAVista() {
        AvisosDeAtualizacao.emPrimeiroPlano = { true }
    }

    @After
    fun restaurar() {
        AvisosDeAtualizacao.emPrimeiroPlano = primeiroPlanoOriginal
    }

    private fun notificacoes() =
        shadowOf(contexto.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)

    @Test
    fun `status do instalador vira o desfecho certo`() {
        assertEquals(
            DesfechoDaInstalacao.PEDIR_CONFIRMACAO,
            DesfechoDaInstalacao.doStatus(PackageInstaller.STATUS_PENDING_USER_ACTION),
        )
        assertEquals(DesfechoDaInstalacao.CONCLUIDA, DesfechoDaInstalacao.doStatus(PackageInstaller.STATUS_SUCCESS))
        val abortada = PackageInstaller.STATUS_FAILURE_ABORTED
        assertEquals(DesfechoDaInstalacao.CANCELADA, DesfechoDaInstalacao.doStatus(abortada))
        val conflito = PackageInstaller.STATUS_FAILURE_CONFLICT
        assertEquals(DesfechoDaInstalacao.FALHOU, DesfechoDaInstalacao.doStatus(conflito))
        assertEquals(DesfechoDaInstalacao.FALHOU, DesfechoDaInstalacao.doStatus(PackageInstaller.STATUS_FAILURE))
    }

    @Test
    fun `quando o sistema pede confirmacao a tela dele e aberta`() {
        val confirmacao = Intent("android.content.pm.action.CONFIRM_INSTALL").setPackage("com.android.packageinstaller")
        val status = Intent(InstaladorDeApk.ACAO_STATUS)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, confirmacao)

        ReceptorDeInstalacao().onReceive(contexto, status)

        val aberta = shadowOf(contexto).nextStartedActivity
        assertNotNull(aberta)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", aberta.action)
        assertTrue(aberta.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun `com o app em segundo plano a confirmacao vira notificacao`() {
        AvisosDeAtualizacao.emPrimeiroPlano = { false }
        val confirmacao = Intent("android.content.pm.action.CONFIRM_INSTALL").setPackage("com.android.packageinstaller")
        val status = Intent(InstaladorDeApk.ACAO_STATUS)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, confirmacao)

        ReceptorDeInstalacao().onReceive(contexto, status)

        assertNull(shadowOf(contexto).nextStartedActivity)
        assertNotNull(notificacoes().getNotification(AvisosDeAtualizacao.ID_CONTINUAR))

        ReceptorAppAtualizado.limparAviso(contexto)
        assertNull(notificacoes().getNotification(AvisosDeAtualizacao.ID_CONTINUAR))
    }

    @Test
    fun `falha depois do commit cai no instalador do sistema com o mesmo apk`() {
        val pasta = File(contexto.cacheDir, InstaladorDeApk.PASTA_ATUALIZACOES).apply { mkdirs() }
        val apk = File(pasta, "LylyReader-9.9.9.apk").apply { writeText("apk") }
        val marca = System.currentTimeMillis()
        AppPrefs(contexto).atualizacaoIniciadaMs = marca
        val status = Intent(InstaladorDeApk.ACAO_STATUS)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            .putExtra(InstaladorDeApk.EXTRA_APK, apk.absolutePath)

        ReceptorDeInstalacao().onReceive(contexto, status)

        val aberta = shadowOf(contexto).nextStartedActivity
        assertNotNull("o instalador do sistema deveria abrir", aberta)
        assertEquals(Intent.ACTION_VIEW, aberta.action)
        assertEquals("application/vnd.android.package-archive", aberta.type)
        // O plano B ainda pode instalar: a marca fica para o aviso de "app atualizado" depois da troca.
        assertEquals(marca, AppPrefs(contexto).atualizacaoIniciadaMs)
    }

    @Test
    fun `so aceita apk que esta na pasta de atualizacoes`() {
        val pasta = File(contexto.cacheDir, InstaladorDeApk.PASTA_ATUALIZACOES).apply { mkdirs() }
        val dentro = File(pasta, "LylyReader-1.apk").apply { writeText("apk") }
        val fora = File(contexto.cacheDir, "outro.apk").apply { writeText("apk") }
        val texto = File(pasta, "notas.txt").apply { writeText("x") }

        assertEquals(dentro.canonicalFile, InstaladorDeApk.apkDaPastaDeAtualizacoes(contexto, dentro.absolutePath))
        assertNull(InstaladorDeApk.apkDaPastaDeAtualizacoes(contexto, fora.absolutePath))
        assertNull(InstaladorDeApk.apkDaPastaDeAtualizacoes(contexto, texto.absolutePath))
        assertNull(InstaladorDeApk.apkDaPastaDeAtualizacoes(contexto, "${pasta.absolutePath}/../outro.apk"))
        assertNull(InstaladorDeApk.apkDaPastaDeAtualizacoes(contexto, null))
    }

    @Test
    fun `falha na instalacao limpa a marca e nao abre nada`() {
        AppPrefs(contexto).atualizacaoIniciadaMs = System.currentTimeMillis()
        val status = Intent(InstaladorDeApk.ACAO_STATUS)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_INVALID)

        ReceptorDeInstalacao().onReceive(contexto, status)

        assertEquals(0L, AppPrefs(contexto).atualizacaoIniciadaMs)
        assertNull(shadowOf(contexto).nextStartedActivity)
    }

    @Test
    fun `status de outra origem e ignorado`() {
        val estranho = Intent("outra.acao")
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid")))

        ReceptorDeInstalacao().onReceive(contexto, estranho)

        assertNull(shadowOf(contexto).nextStartedActivity)
    }

    @Test
    fun `instalador cria a sessao com o apk e marca a atualizacao`() {
        val apk = File(contexto.cacheDir, "LylyReader-teste.apk").apply { writeBytes(ByteArray(TAMANHO_APK) { 7 }) }

        val resultado = runBlocking { InstaladorDeApk.instalar(contexto, apk) }

        assertTrue(resultado.exceptionOrNull()?.toString().orEmpty(), resultado.isSuccess)
        val sessao = contexto.packageManager.packageInstaller.getSessionInfo(resultado.getOrThrow())
        assertNotNull(sessao)
        assertEquals(contexto.packageName, sessao!!.appPackageName)
        assertTrue(AppPrefs(contexto).atualizacaoIniciadaMs > 0L)
    }

    @Test
    fun `apk que sumiu nao cria sessao nem marca atualizacao`() {
        val resultado = runBlocking { InstaladorDeApk.instalar(contexto, File(contexto.cacheDir, "nao-existe.apk")) }

        assertTrue(resultado.isFailure)
        assertEquals(0L, AppPrefs(contexto).atualizacaoIniciadaMs)
    }

    @Test
    fun `depois de atualizar pelo app ele reabre, avisa e apaga o apk baixado`() {
        registrarTelaInicial()
        val pasta = File(contexto.cacheDir, "atualizacoes").apply { mkdirs() }
        val baixado = File(pasta, "LylyReader-9.9.9.apk").apply { writeText("apk") }
        AppPrefs(contexto).atualizacaoIniciadaMs = System.currentTimeMillis() - UM_MINUTO_MS

        ReceptorAppAtualizado().onReceive(contexto, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))

        val aberta = shadowOf(contexto).nextStartedActivity
        assertNotNull("o app deveria reabrir", aberta)
        assertEquals(contexto.packageName, aberta.component?.packageName)
        val gerenciador = contexto.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(shadowOf(gerenciador).getNotification(ReceptorAppAtualizado.NOTIF_ID))
        assertEquals(0L, AppPrefs(contexto).atualizacaoIniciadaMs)
        assertTrue(!baixado.exists())

        ReceptorAppAtualizado.limparAviso(contexto)
        assertNull(shadowOf(gerenciador).getNotification(ReceptorAppAtualizado.NOTIF_ID))
    }

    @Test
    fun `atualizacao feita por outro caminho nao abre o app`() {
        registrarTelaInicial()
        AppPrefs(contexto).atualizacaoIniciadaMs = 0L

        ReceptorAppAtualizado().onReceive(contexto, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))

        assertNull(shadowOf(contexto).nextStartedActivity)
        val gerenciador = contexto.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNull(shadowOf(gerenciador).getNotification(ReceptorAppAtualizado.NOTIF_ID))
    }

    /** Sem a Application do app, o Robolectric não monta sozinho a tela de abertura que o launcher usaria. */
    private fun registrarTelaInicial() {
        val abrir = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(contexto.packageName)
        val info = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = contexto.packageName
                name = "com.jonjonesbr.audiobookgen.ui.MainActivity"
            }
        }
        shadowOf(contexto.packageManager).addResolveInfoForIntent(abrir, info)
    }

    private companion object {
        const val TAMANHO_APK = 2048
        const val UM_MINUTO_MS = 60_000L
    }
}
