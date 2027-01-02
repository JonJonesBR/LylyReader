package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.ResultadoSintese
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import io.mockk.every
import io.mockk.spyk
import io.mockk.unmockkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PreparoDeCapituloConcorrenciaTest {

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
    fun `preparo azure roda ate tres unidades em paralelo e conclui o capitulo`() = runTest {
        val pico = rodarPreparoComMedicao("azure-pt-BR-AntonioNeural", "azure", totalUnidades = 6)
        assertEquals(3, pico)
        val estado = PreRenderBridge.state.value
        assertNotNull(estado)
        assertEquals(6, estado?.feitos)
        assertTrue(estado?.concluido == true)
        assertNull(estado?.erro)
    }

    @Test
    fun `preparo openai roda ate duas unidades em paralelo e gemini fica em uma`() = runTest {
        assertEquals(2, rodarPreparoComMedicao("openai-alloy", "openai", totalUnidades = 5))
        PreRenderBridge.state.value = null
        assertEquals(1, rodarPreparoComMedicao("gemini-Kore", "gemini", totalUnidades = 4))
    }

    @Test
    fun `lote nao mistura motores diferentes no mesmo bloco`() = runTest {
        val ativos = AtomicInteger(0)
        val motoresSimultaneos = mutableSetOf<String>()
        var misturou = false
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } returns null

        fun motorFake(nome: String) = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                synchronized(motoresSimultaneos) {
                    motoresSimultaneos.add(nome)
                    if (motoresSimultaneos.size > 1) misturou = true
                }
                ativos.incrementAndGet()
                delay(50L)
                ativos.decrementAndGet()
                synchronized(motoresSimultaneos) { motoresSimultaneos.remove(nome) }
                return "$texto.wav"
            }
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        val preparo = PreparoDeCapitulo(
            ctx,
            this,
            PreparoDeCapitulo.Callbacks(
                ritmoAtual = { 100 },
                vozAtual = { "openai-alloy" },
                estadoDaLeitura = { GuidedState(index = -1, isPlaying = false, isLoading = false) },
                leituraPausada = { true },
                leituraSintetizando = { false },
                criarSintetizador = { motor -> motorFake(motor) },
                liberarGerenciador = {},
            ),
            dispatcher,
        )
        val unidades = listOf(
            0 to ("A" to "openai-alloy"),
            1 to ("B" to "kokoro-pf-dora"),
            2 to ("C" to "openai-alloy"),
            3 to ("D" to "openai-nova"),
        )
        preparo.iniciar(unidades, "openai-alloy", 100, "openai", "Livro")
        testScheduler.advanceUntilIdle()

        assertTrue("Lote não deve misturar motores diferentes", !misturou)
        assertTrue(PreRenderBridge.state.value?.concluido == true)
    }

    @Test
    fun `falhas consecutivas em lote param ao atingir limite`() = runTest {
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } returns null
        val chamadas = AtomicInteger(0)
        val falho = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
                chamadas.incrementAndGet()
                delay(20L)
                return null
            }
            override fun ultimoErro(): String = "erro de rede"
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val preparo = PreparoDeCapitulo(
            ctx,
            this,
            PreparoDeCapitulo.Callbacks(
                ritmoAtual = { 100 },
                vozAtual = { "azure-pt-BR-AntonioNeural" },
                estadoDaLeitura = { GuidedState(index = -1, isPlaying = false, isLoading = false) },
                leituraPausada = { true },
                leituraSintetizando = { false },
                criarSintetizador = { falho },
                liberarGerenciador = {},
            ),
            dispatcher,
        )
        val unidades = List(12) { i -> i to ("Parágrafo $i" to "azure-pt-BR-AntonioNeural") }
        preparo.iniciar(unidades, "azure-pt-BR-AntonioNeural", 100, "azure", "Livro")
        testScheduler.advanceUntilIdle()

        assertNotNull(PreRenderBridge.state.value?.erro)
        // Lotes de 3: após 2 lotes (6 unidades), atinge MAX_FALHAS_PRERENDER (5) e encerra sem rodar os demais.
        assertEquals(6, chamadas.get())
    }

    @Test
    fun `erro de uma unidade em lote paralelo nao e apagado pelo sucesso de outra`() = runTest {
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } returns null
        val sintetizador = object : TtsSynthesizer {
            @Volatile private var ultimo: String? = null
            override fun ultimoErro(): String? = ultimo
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
                (sintetizarComErro(texto, voz, ritmo) as? ResultadoSintese.Sucesso)?.caminho
            override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
                return if (texto.startsWith("Falha")) {
                    ultimo = "HTTP 429 rate limit"
                    delay(10L)
                    // Enquanto isso a outra unidade limpa `ultimo`, mas o retorno por chamada preserva o motivo.
                    ResultadoSintese.Falha("HTTP 429 rate limit")
                } else {
                    delay(5L)
                    ultimo = null
                    ResultadoSintese.Sucesso("$texto.mp3")
                }
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val preparo = PreparoDeCapitulo(
            ctx,
            this,
            PreparoDeCapitulo.Callbacks(
                ritmoAtual = { 100 },
                vozAtual = { "azure-pt-BR-AntonioNeural" },
                estadoDaLeitura = { GuidedState(index = -1, isPlaying = false, isLoading = false) },
                leituraPausada = { true },
                leituraSintetizando = { false },
                criarSintetizador = { sintetizador },
                liberarGerenciador = {},
            ),
            dispatcher,
        )
        val unidades = listOf(
            0 to ("Ok 0" to "azure-pt-BR-AntonioNeural"),
            1 to ("Falha 1" to "azure-pt-BR-AntonioNeural"),
            2 to ("Falha 2" to "azure-pt-BR-AntonioNeural"),
            3 to ("Falha 3" to "azure-pt-BR-AntonioNeural"),
            4 to ("Falha 4" to "azure-pt-BR-AntonioNeural"),
            5 to ("Falha 5" to "azure-pt-BR-AntonioNeural"),
        )
        preparo.iniciar(unidades, "azure-pt-BR-AntonioNeural", 100, "azure", "Livro")
        testScheduler.advanceUntilIdle()

        assertEquals(
            context.getString(R.string.erro_tts_limite_requisicoes),
            PreRenderBridge.state.value?.erro,
        )
    }

    @Test
    fun `preAquecerVozLocal ignora silenciosamente motores sem modelo baixado e motores online`() = runTest {
        val pares = listOf(
            "kokoro-pf-dora" to "kokoro",
            "tinyvoca-pt-maria" to "kokoro",
            "kitten-en-bella" to "kokoro",
            "pocket-ptbr-rafael" to "pocket",
            "phonon-ptbr-1" to "phonon",
            "moss-ptbr-1" to "moss",
            "pokka-mini-pt-alice" to "pokka",
            "zonos3-pt-leonor" to "zonos",
            "neutts-ptbr-1" to "neutts",
            "supertonic-v3-pt-1" to "onnx",
            "pt-BR-ThalitaMultilingualNeural" to "edge",
        )
        for ((voz, motor) in pares) {
            preAquecerVozLocal(context, voz, motor)
        }
    }

    private fun TestScope.rodarPreparoComMedicao(voz: String, motor: String, totalUnidades: Int): Int {
        val ativos = AtomicInteger(0)
        val pico = AtomicInteger(0)
        val ctx = spyk(context)
        every { ctx.startForegroundService(any()) } returns null
        val sintetizador = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                val agora = ativos.incrementAndGet()
                pico.accumulateAndGet(agora, ::maxOf)
                delay(50L)
                ativos.decrementAndGet()
                return "$texto.mp3"
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val preparo = PreparoDeCapitulo(
            ctx,
            this,
            PreparoDeCapitulo.Callbacks(
                ritmoAtual = { 100 },
                vozAtual = { voz },
                estadoDaLeitura = { GuidedState(index = -1, isPlaying = false, isLoading = false) },
                leituraPausada = { true },
                leituraSintetizando = { false },
                criarSintetizador = { sintetizador },
                liberarGerenciador = {},
            ),
            dispatcher,
        )
        val unidades = List(totalUnidades) { i -> i to ("Trecho $i" to voz) }
        preparo.iniciar(unidades, voz, 100, motor, "Livro")
        testScheduler.advanceUntilIdle()
        return pico.get()
    }
}
