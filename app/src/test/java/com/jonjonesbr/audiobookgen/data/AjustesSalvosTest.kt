package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Ajustes gravados chegam ao arquivo de preferências no disco, que é o que sobrevive a fechar o app.
 * Cobre no CI o passo "ajustes salvos depois de fechar o app" do teste manual.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AjustesSalvosTest {

    private val contexto: Context = ApplicationProvider.getApplicationContext()

    private fun arquivoNoDisco(): String {
        // O mesmo que o Android faz ao pausar ou parar a tela: espera o que o apply() deixou pendente ir ao disco.
        Class.forName("android.app.QueuedWork").getMethod("waitToFinish").invoke(null)
        val arquivo = File(contexto.dataDir, "shared_prefs/${AppPrefs.NAME}.xml")
        assertTrue("o arquivo de ajustes não foi gravado em ${arquivo.path}", arquivo.exists())
        return arquivo.readText()
    }

    @Test
    fun `ajustes gravados vao para o disco e voltam ao abrir de novo`() {
        AppPrefs(contexto).apply {
            verificarAtualizacoesAuto = false
            ritmo = RITMO
            motorTts = "onnx"
            vozSelecionada = VOZ
            estiloDeRitmo = EstiloDeRitmo.FLUIDA
            guidedSpeedMult = VELOCIDADE
            readerTema = TEMA
        }

        val xml = arquivoNoDisco()
        assertTrue(xml, xml.contains("""<boolean name="verificar_atualizacoes_auto" value="false" />"""))
        assertTrue(xml, xml.contains("""<int name="ritmo" value="$RITMO" />"""))
        assertTrue(xml, xml.contains("""<string name="motor_tts">onnx</string>"""))

        val reaberto = AppPrefs(contexto)
        assertFalse(reaberto.verificarAtualizacoesAuto)
        assertEquals(RITMO, reaberto.ritmo)
        assertEquals("onnx", reaberto.motorTts)
        assertEquals(VOZ, reaberto.vozSelecionada)
        assertEquals(EstiloDeRitmo.FLUIDA, reaberto.estiloDeRitmo)
        assertEquals(VELOCIDADE, reaberto.guidedSpeedMult, 1e-6f)
        assertEquals(TEMA, reaberto.readerTema)
    }

    @Test
    fun `verificacao automatica de atualizacao vem ligada e volta a ligar`() {
        val prefs = AppPrefs(contexto)
        assertTrue(prefs.verificarAtualizacoesAuto)

        prefs.verificarAtualizacoesAuto = false
        prefs.verificarAtualizacoesAuto = true

        assertTrue(AppPrefs(contexto).verificarAtualizacoesAuto)
        assertTrue(arquivoNoDisco().contains("""<boolean name="verificar_atualizacoes_auto" value="true" />"""))
    }

    private companion object {
        const val RITMO = 130
        const val VOZ = "pt-BR-FranciscaNeural"
        const val VELOCIDADE = 1.25f
        const val TEMA = 2
    }
}
