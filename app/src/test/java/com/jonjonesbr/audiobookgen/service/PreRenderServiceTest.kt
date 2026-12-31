package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Recusa do sistema ao iniciar o [PreRenderService] em segundo plano (tela apagada, Android 12+). O preparo
 * é só antecipação: nada pode lançar e o estado publicado não pode ficar pendurado.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PreRenderServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CrashLogWriter.clearAllLogs(context)
        CrashLogWriter.init(context)
    }

    @After
    fun tearDown() {
        unmockkAll()
        PreRenderBridge.state.value = null
        PreRenderBridge.cancelar = null
        CrashLogWriter.clearAllLogs(context)
        CrashLogWriter::class.java.getDeclaredField("appContext")
            .apply { isAccessible = true }
            .set(null, null)
    }

    @Test
    fun `start devolve falso e registra a recusa quando startForegroundService lança`() {
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } throws IllegalStateException("bloqueado em segundo plano")

        val iniciou = PreRenderService.start(ctx)

        assertFalse(iniciou)
        val arquivos = CrashLogWriter.getLogFiles(context)
        assertEquals(1, arquivos.size)
        assertTrue(arquivos.first().readText().contains("PreRenderService.start"))
    }

    @Test
    fun `preparo recusado nao lanca e deixa a bridge ociosa`() {
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } throws IllegalStateException("bloqueado em segundo plano")
        val preparo = PreparoDeCapitulo(
            ctx,
            CoroutineScope(Dispatchers.Unconfined),
            PreparoDeCapitulo.Callbacks(
                ritmoAtual = { 0 },
                vozAtual = { "voz" },
                estadoDaLeitura = { error("não deveria ser lido sem preparo") },
                leituraPausada = { false },
                leituraSintetizando = { false },
                criarSintetizador = { mockk(relaxed = true) },
                liberarGerenciador = {}
            )
        )

        preparo.iniciar(listOf(0 to ("Um parágrafo." to "voz")), "voz", 0, "edge", "Livro")

        assertNull(PreRenderBridge.state.value)
        assertNull(PreRenderBridge.cancelar)
        assertFalse(preparo.ativo())
    }
}
