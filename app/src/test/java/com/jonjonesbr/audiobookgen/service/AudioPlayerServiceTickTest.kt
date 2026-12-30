package com.jonjonesbr.audiobookgen.service

import android.app.Activity
import android.app.Application
import com.jonjonesbr.audiobookgen.util.VisibilidadeDoApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@Suppress("MagicNumber")
class AudioPlayerServiceTickTest {

    @After
    fun limparVisibilidade() {
        VisibilidadeDoApp.resetarParaTeste()
    }

    @Test
    fun intervaloTickDesaceleraEmSegundoPlanoEMantem500MsVisivel() {
        assertEquals(TICK_INTERVAL_PLAYER_MS, intervaloTickPlayerMs(appVisivel = true, monitorado = true))
        assertEquals(TICK_INTERVAL_PLAYER_BG_MS, intervaloTickPlayerMs(appVisivel = false, monitorado = true))
        assertEquals(TICK_INTERVAL_PLAYER_MS, intervaloTickPlayerMs(appVisivel = false, monitorado = false))
    }

    @Test
    fun calcularDeltaEscutaLimitaNegativosESaltosLongos() {
        assertEquals(500L, calcularDeltaEscutaMs(agoraMonoMs = 1_500L, anteriorMonoMs = 1_000L))
        assertEquals(5_000L, calcularDeltaEscutaMs(agoraMonoMs = 6_000L, anteriorMonoMs = 1_000L))
        assertEquals(0L, calcularDeltaEscutaMs(agoraMonoMs = 900L, anteriorMonoMs = 1_000L))
        assertEquals(MAX_DELTA_ESCUTA_MS, calcularDeltaEscutaMs(agoraMonoMs = 50_000L, anteriorMonoMs = 1_000L))
    }

    @Test
    fun visibilidadeDoAppPublicaStateFlowAoIniciarEPararActivity() {
        VisibilidadeDoApp.resetarParaTeste()
        assertFalse(VisibilidadeDoApp.monitorado)
        assertFalse(VisibilidadeDoApp.visivel.value)

        val app = RuntimeEnvironment.getApplication()
        VisibilidadeDoApp.registrar(app)
        assertTrue(VisibilidadeDoApp.monitorado)
        assertFalse(VisibilidadeDoApp.appVisivel)
        assertFalse(VisibilidadeDoApp.visivel.value)

        val controller = Robolectric.buildActivity(Activity::class.java).create().start()
        assertTrue(VisibilidadeDoApp.appVisivel)
        assertTrue(VisibilidadeDoApp.visivel.value)

        controller.stop()
        assertFalse(VisibilidadeDoApp.appVisivel)
        assertFalse(VisibilidadeDoApp.visivel.value)
    }
}
