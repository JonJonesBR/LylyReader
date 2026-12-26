package com.jonjonesbr.audiobookgen.ui

import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.service.SleepTimerManager
import com.jonjonesbr.audiobookgen.service.SonecaAudio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import java.util.Date

class TelaDeTesteDaSoneca : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class SleepTimerDialogTest {
    private val timer = SleepTimerManager
    private val fila = shadowOf(Looper.getMainLooper())

    @After
    fun limpar() {
        timer.cancel()
        fila.idle()
    }

    private fun abrir(tela: TelaDeTesteDaSoneca): BottomSheetDialog {
        SleepTimerDialog.show(tela)
        fila.idle()
        return requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog)
    }

    private fun comTela(teste: (TelaDeTesteDaSoneca) -> Unit) {
        val controle = Robolectric.buildActivity(TelaDeTesteDaSoneca::class.java).setup()
        try {
            teste(controle.get())
        } finally {
            controle.pause().stop().destroy()
        }
    }

    @Test
    fun notificacaoGuardaARetomadaDoAudioAoCarregarESoSubstituiComNovoTimer() {
        comTela { tela ->
            var posicao: Long? = null
            val estado = PlayerState(caminho = "audio", duration = 90_000)
            val soneca = SonecaAudio(AppPrefs(tela), { estado }) { posicao }
            soneca.alternarPreset()
            assertNull(soneca.inicio())
            soneca.aoFicarPronto("audio", 32_100)
            assertEquals(32_100L, soneca.inicio())
            posicao = 65_432L
            soneca.alternarPreset()
            assertEquals(32_100L, soneca.inicio())
            timer.cancel()
            soneca.alternarPreset()
            assertEquals(65_432L, soneca.inicio())
        }
    }

    @Test
    fun inicioDaSonecaFicaSeparadoPorLivroEModoEValidaOsLimites() {
        comTela { tela ->
            val prefs = AppPrefs(tela)
            prefs.salvarInicioSonecaGuiada("a", AppPrefs.InicioGuiada(0, 42))
            prefs.salvarInicioSonecaAudio("a", 12_345L)
            prefs.salvarInicioSonecaGuiada("b", AppPrefs.InicioGuiada(7, 42))
            prefs.salvarPosicaoLeitura("a", 9, 10)
            val nova = AppPrefs(tela)
            assertEquals(0, nova.inicioSonecaGuiada("a")?.indice)
            assertEquals(7, nova.inicioSonecaGuiada("b")?.indice)
            assertNull(nova.inicioSonecaGuiada("c"))
            assertNull(nova.inicioSonecaAudio("b", 20_000))
            assertEquals(12_345L, nova.inicioSonecaAudio("a", 20_000))
            assertNull(nova.inicioSonecaAudio("a", 12_345))
            nova.salvarInicioSonecaGuiada("a", AppPrefs.InicioGuiada(3, 42))
            assertEquals(3, prefs.inicioSonecaGuiada("a")?.indice)
        }
    }

    @Test
    fun voltaAoPontoDaAtivacaoMesmoDepoisDeProlongarEExpirar() {
        comTela { tela ->
            var posicao = 10
            var tocou = -1
            fun abrirComRetorno(): BottomSheetDialog {
                val prefs = AppPrefs(tela)
                SleepTimerDialog.show(tela, 2L, aoArmar = {
                    timer.registrarInicio("livro", guiada = true) {
                        prefs.salvarInicioSonecaGuiada("livro", AppPrefs.InicioGuiada(posicao, 42))
                    }
                }) {
                    prefs.inicioSonecaGuiada("livro")?.indice?.let { inicio ->
                        RetornoSoneca(inicio.toString()) { tocou = inicio }
                    }
                }
                fila.idle()
                return requireNotNull(ShadowDialog.getLatestDialog() as? BottomSheetDialog)
            }
            val primeira = abrirComRetorno()
            assertEquals(View.GONE, primeira.findViewById<View>(R.id.btnSonecaVoltar)?.visibility)
            posicao = 12
            requireNotNull(primeira.findViewById<View>(R.id.btnSoneca5)).performClick()
            posicao = 24
            requireNotNull(abrirComRetorno().findViewById<View>(R.id.btnSoneca10)).performClick()
            val segunda = abrirComRetorno()
            requireNotNull(segunda.findViewById<View>(R.id.btnSonecaMais5)).performClick()
            segunda.dismiss()
            fila.idleFor(Duration.ofMinutes(16))
            assertFalse(timer.isActive)
            val voltar = requireNotNull(abrirComRetorno().findViewById<TextView>(R.id.btnSonecaVoltar))
            assertEquals(View.VISIBLE, voltar.visibility)
            assertEquals(tela.getString(R.string.sleep_timer_voltar, "12"), voltar.text.toString())
            voltar.performClick()
            assertEquals(12, tocou)
            assertFalse(timer.isActive)
            requireNotNull(abrirComRetorno().findViewById<View>(R.id.btnSonecaFimCapitulo)).performClick()
            assertEquals(24, AppPrefs(tela).inicioSonecaGuiada("livro")?.indice)
        }
    }

    @Test
    fun prolongarDuranteFadePreservaSessaoEExpiraNoNovoPrazo() {
        timer.start(60_000L, 1L)
        fila.idleFor(Duration.ofSeconds(45))
        assertEquals(0.5f, timer.volumeFactor.value, 0.001f)
        timer.assumirSessaoNova(2L)
        timer.prolongar(5)
        assertEquals(315_000L, timer.remainingMs.value)
        assertEquals(6, timer.armedMinutes.value)
        assertEquals(2L, timer.armedToken)
        assertEquals(2L, timer.confirmacaoTrocaPendente.value)
        assertEquals(1f, timer.volumeFactor.value, 0.001f)
        fila.idleFor(Duration.ofSeconds(314))
        assertEquals(1_000L, timer.remainingMs.value)
        fila.idleFor(Duration.ofSeconds(1))
        timer.prolongar(15)
        assertFalse(timer.isActive)
        assertNull(timer.armedMinutes.value)
    }

    @Test
    fun atalhosSomamAoRestanteEAtualizamHorarioSemTrocarModoDeCapitulo() {
        comTela { tela ->
            val folha = abrir(tela)
            val linha = requireNotNull(folha.findViewById<View>(R.id.linhaSonecaProlongar))
            assertEquals(View.GONE, linha.visibility)
            val inicio = SystemClock.elapsedRealtime()
            timer.start(600_000L)
            fila.idleFor(Duration.ofSeconds(23))
            assertEquals(View.VISIBLE, linha.visibility)
            linha.findViewById<View>(R.id.btnSonecaMais5).performClick()
            // O relógio do emulador também avança durante os cliques. O prazo deve cair
            // exatamente 30 minutos após o início, seja qual for o instante do segundo toque.
            val antes = SystemClock.elapsedRealtime()
            linha.findViewById<View>(R.id.btnSonecaMais15).performClick()
            val depois = SystemClock.elapsedRealtime()
            val restante = requireNotNull(timer.remainingMs.value)
            assertTrue(inicio + 1_800_000L in (antes + restante)..(depois + restante))
            fila.idle()
            val hora = DateFormat.getTimeFormat(tela).format(Date(System.currentTimeMillis() + restante))
            val pausa = linha.findViewById<TextView>(R.id.tvSonecaPausa)
            assertEquals(tela.getString(R.string.sleep_timer_pause_at, hora), pausa.text.toString())
            timer.armarFimDoCapitulo(7L)
            fila.idle()
            assertEquals(View.GONE, linha.visibility)
            timer.prolongar(5)
            assertTrue(timer.fimDoCapitulo.value)
            assertNull(timer.remainingMs.value)
            folha.dismiss()
        }
    }

    @Test
    fun controleMemorizaDuracaoSemArmarAoReabrir() {
        comTela { tela ->
            val prefs = AppPrefs(tela)
            prefs.sonecaPersonalizadaMin = 30
            val folha = abrir(tela)
            val slider = requireNotNull(folha.findViewById<Slider>(R.id.sliderSoneca))
            assertEquals(30f, slider.value, 0f)
            slider.onKeyDown(KeyEvent.KEYCODE_PLUS, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PLUS))
            assertEquals(35, prefs.sonecaPersonalizadaMin)
            assertEquals(35, timer.armedMinutes.value)
            requireNotNull(folha.findViewById<View>(R.id.btnSonecaOff)).performClick()
            val nova = abrir(tela)
            assertFalse(timer.isActive)
            assertEquals(35f, requireNotNull(nova.findViewById<Slider>(R.id.sliderSoneca)).value, 0f)
            requireNotNull(nova.findViewById<View>(R.id.btnSonecaRepetir)).performClick()
            assertEquals(35, timer.armedMinutes.value)
            assertNull(timer.armedToken)
        }
    }
}
