package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.data.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * O .zip de backup feito pelo app volta a ser lido pelo app: exportar, mudar os ajustes e importar o arquivo
 * restaura o que estava salvo. Cobre no CI o passo "importar um .zip" do teste manual.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupZipIdaEVoltaTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val contexto: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `exportar e importar o zip de backup restaura os ajustes`() {
        val prefs = AppPrefs(contexto).apply {
            ritmo = RITMO
            motorTts = "onnx"
            estiloDeRitmo = EstiloDeRitmo.NATURAL
            readerTema = TEMA
        }
        val arquivo = pasta.newFile("lylyreader-backup.zip")
        val uri = Uri.fromFile(arquivo)

        BackupUseCase(contexto).exportar(uri).getOrThrow()
        val entradas = ZipFile(arquivo).use { zip -> zip.entries().toList().map { it.name } }
        assertTrue(entradas.toString(), "config.json" in entradas && "versao.json" in entradas)

        prefs.ritmo = AppPrefs.RITMO_DEFAULT
        prefs.motorTts = "edge"
        prefs.estiloDeRitmo = EstiloDeRitmo.CALMA
        prefs.readerTema = 0

        val resumo = BackupUseCase(contexto).importar(uri).getOrThrow()

        assertTrue(resumo.configImportado)
        val restaurado = AppPrefs(contexto)
        assertEquals(RITMO, restaurado.ritmo)
        assertEquals("onnx", restaurado.motorTts)
        assertEquals(EstiloDeRitmo.NATURAL, restaurado.estiloDeRitmo)
        assertEquals(TEMA, restaurado.readerTema)
    }

    @Test
    fun `arquivo que nao e zip de backup e recusado sem mexer nos ajustes`() {
        AppPrefs(contexto).ritmo = RITMO
        val falso = pasta.newFile("nao-e-backup.zip").apply { writeText("isto não é um zip") }

        val resultado = BackupUseCase(contexto).importar(Uri.fromFile(falso))

        assertTrue(resultado.isFailure)
        assertEquals(RITMO, AppPrefs(contexto).ritmo)
    }

    @Test
    fun restauracaoParcialExigeConfirmacaoAntesDeAlterarAjustes() {
        val arquivo = pasta.newFile("parcial.zip")
        ZipOutputStream(arquivo.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("config.json"))
            zip.write("""{"ritmo":$RITMO}""".toByteArray())
            zip.putNextEntry(ZipEntry("progresso.json"))
            zip.write("invalido".toByteArray())
        }
        val uri = Uri.fromFile(arquivo)
        val backup = BackupUseCase(contexto)
        AppPrefs(contexto).ritmo = AppPrefs.RITMO_DEFAULT
        val aviso = backup.importar(uri).exceptionOrNull() as BackupParcial
        assertEquals(setOf("progresso.json"), aviso.invalidas)
        assertEquals(AppPrefs.RITMO_DEFAULT, AppPrefs(contexto).ritmo)
        backup.importar(uri, aviso.invalidas).getOrThrow()
        assertEquals(RITMO, AppPrefs(contexto).ritmo)
    }

    private companion object {
        const val RITMO = 140
        const val TEMA = 1
    }
}
