package com.jonjonesbr.audiobookgen.service

import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchAdaptativoTest {
    private val voz = "pt-BR-ThalitaMultilingualNeural"

    private fun TestScope.anteciparEdge(demoraMs: Long): PrefetchDeParagrafos {
        val sintetizador = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                delay(if (texto == "Agora") demoraMs else 10_000L)
                return "$texto.mp3"
            }
        }
        return anteciparEdge(sintetizador)
    }

    private fun TestScope.anteciparEdge(sintetizador: TtsSynthesizer): PrefetchDeParagrafos {
        val prefetch = PrefetchDeParagrafos(
            backgroundScope,
            PrefetchDeParagrafos.Callbacks(
                paragrafos = { listOf(Paragrafo("Agora", 0, 0), Paragrafo("Depois", 6, 0)) },
                vozEMotorAtuais = { voz to "edge" },
                ritmoAtual = { 100 },
                usaPipelineDeOracoes = { false },
                criarSintetizador = { sintetizador }
            ),
            StandardTestDispatcher(testScheduler)
        )
        prefetch.agendar(0)
        testScheduler.runCurrent()
        return prefetch
    }

    @Test
    fun viradaAproveitaOAudioEmAndamentoSemAguardarOsDemais() = runTest {
        val prefetch = anteciparEdge(200L)
        prefetch.concluirNaVirada(0, "edge", voz, 100, "Agora")
        assertEquals(200L, testScheduler.currentTime)
        assertEquals("Agora.mp3", prefetch.buscar(0, voz, 100, "Agora".hashCode())?.path)
        assertNull(prefetch.obter(1))
        assertFalse(prefetch.ativo())
    }

    @Test
    fun viradaComRedeLentaLiberaInicioRapidoAoAtingirLimite() = runTest {
        val prefetch = anteciparEdge(5_000L)
        prefetch.concluirNaVirada(0, "edge", voz, 100, "Agora")
        assertEquals(450L, testScheduler.currentTime)
        assertNull(prefetch.obter(0))
        assertFalse(prefetch.ativo())
    }

    @Test
    fun naoEsperaQuandoMotorVozRitmoOuTextoMudam() = runTest {
        anteciparEdge(200L).concluirNaVirada(0, "android", voz, 100, "Agora")
        anteciparEdge(200L).concluirNaVirada(0, "edge", "outra", 100, "Agora")
        anteciparEdge(200L).concluirNaVirada(0, "edge", voz, 110, "Agora")
        anteciparEdge(200L).concluirNaVirada(0, "edge", voz, 100, "Outro")
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun cancelarDuranteViradaNaoCancelaNovaJanela() = runTest {
        val prefetch = anteciparEdge(200L)
        val espera = launch { prefetch.concluirNaVirada(0, "edge", voz, 100, "Agora") }
        testScheduler.runCurrent()
        assertTrue(espera.isActive)
        prefetch.cancelarELimpar()
        prefetch.agendar(1)
        espera.join()
        assertEquals(0L, testScheduler.currentTime)
        assertNull(prefetch.obter(0))
        assertTrue(prefetch.ativo())
    }

    @Test
    fun retornoDepoisDoCancelamentoDescartaAudioEMarcas() = runTest {
        val audio = File.createTempFile("paragrafo_", ".mp3")
        val marcas = File("${audio.absolutePath}.words.json").apply { writeText("[]") }
        try {
            val motor = object : TtsSynthesizer {
                override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                    if (texto != "Agora") delay(10_000L)
                    withContext(NonCancellable) { delay(500L) }
                    return audio.absolutePath
                }
            }
            val prefetch = anteciparEdge(motor)
            prefetch.concluirNaVirada(0, "edge", voz, 100, "Agora")
            assertTrue(audio.exists())
            testScheduler.advanceTimeBy(100L)
            assertFalse(audio.exists())
            assertFalse(marcas.exists())
            assertNull(prefetch.obter(0))
        } finally {
            audio.delete()
            marcas.delete()
        }
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun removerForaDaJanelaApagaApenasTemporariosDeParagrafoENaoCacheLru() = runTest {
        val dir = File(System.getProperty("java.io.tmpdir"), "prefetch-clean-${System.nanoTime()}").apply { mkdirs() }
        val tempMp3 = File(dir, "paragrafo_abcd1234.mp3").apply { writeText("audio") }
        val tempWords = File(dir, "paragrafo_abcd1234.mp3.words.json").apply { writeText("[]") }
        val cacheLru = File(dir, "tts_v2_deadbeef.wav").apply { writeText("cache") }

        val prefetch = PrefetchDeParagrafos(
            coroutineScope = backgroundScope,
            callbacks = PrefetchDeParagrafos.Callbacks(
                paragrafos = { listOf(Paragrafo("a", 0, 0), Paragrafo("b", 2, 0)) },
                vozEMotorAtuais = { "pt-BR-ThalitaMultilingualNeural" to "edge" },
                ritmoAtual = { 100 },
                usaPipelineDeOracoes = { false },
                criarSintetizador = {
                    mockk<TtsSynthesizer>().also { s ->
                        coEvery { s.synthesize(any(), any(), any()) } returns null
                        every { s.ultimoErro() } returns null
                    }
                }
            )
        )
        try {
            prefetch.registrar(0, PrefetchedAudio(tempMp3.absolutePath, "v", 100, 1))
            prefetch.registrar(1, PrefetchedAudio(cacheLru.absolutePath, "v", 100, 2))

            prefetch.removerOnde { chave, _ -> chave <= 1 }

            assertFalse("Temporário paragrafo_* deveria ter sido apagado", tempMp3.exists())
            assertFalse("Sidecar .words.json deveria ter sido apagado", tempWords.exists())
            assertTrue("Arquivo do TtsChunkCache não deve ser apagado", cacheLru.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concorrenciaOnlineLiberaParalelismoParaEdgeAzureOpenAiEMantemUmNosDemais() {
        assertEquals(2, PrefetchDeParagrafos.concorrenciaOnline("edge"))
        assertEquals(3, PrefetchDeParagrafos.concorrenciaOnline("azure"))
        assertEquals(2, PrefetchDeParagrafos.concorrenciaOnline("openai"))
        assertEquals(1, PrefetchDeParagrafos.concorrenciaOnline("gemini"))
        assertEquals(1, PrefetchDeParagrafos.concorrenciaOnline("openrouter"))
        assertEquals(1, PrefetchDeParagrafos.concorrenciaOnline("elevenlabs"))
        assertEquals(1, PrefetchDeParagrafos.concorrenciaOnline("android"))
        assertEquals(1, PrefetchDeParagrafos.concorrenciaOnline("kokoro"))
    }

    @Test
    fun prefetchOnlineRespeitaLimiteDeConcorrenciaPorMotor() = runTest {
        assertEquals(3, medirPicoPrefetch("azure-pt-BR-AntonioNeural", "azure"))
        assertEquals(2, medirPicoPrefetch("openai-alloy", "openai"))
        assertEquals(1, medirPicoPrefetch("gemini-Kore", "gemini"))
    }

    @Test
    fun viradaAproveitaAudioEmAndamentoNoAzureENoOpenAi() = runTest {
        verificarViradaOnline("azure-pt-BR-AntonioNeural", "azure")
        verificarViradaOnline("openai-alloy", "openai")
    }

    private fun TestScope.medirPicoPrefetch(vozTeste: String, motorTeste: String): Int {
        val ativos = AtomicInteger(0)
        val pico = AtomicInteger(0)
        val sintetizador = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                val agora = ativos.incrementAndGet()
                pico.accumulateAndGet(agora, ::maxOf)
                delay(100L)
                ativos.decrementAndGet()
                return "$texto.mp3"
            }
        }
        val paragrafos = List(6) { i -> Paragrafo("Trecho $i", i * 10, 0) }
        val prefetch = PrefetchDeParagrafos(
            backgroundScope,
            PrefetchDeParagrafos.Callbacks(
                paragrafos = { paragrafos },
                vozEMotorAtuais = { vozTeste to motorTeste },
                ritmoAtual = { 100 },
                usaPipelineDeOracoes = { false },
                criarSintetizador = { sintetizador },
            ),
            StandardTestDispatcher(testScheduler),
        )
        prefetch.agendar(0)
        testScheduler.advanceUntilIdle()
        return pico.get()
    }

    private suspend fun TestScope.verificarViradaOnline(vozTeste: String, motorTeste: String) {
        val tempoInicial = testScheduler.currentTime
        val sintetizador = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
                delay(if (texto == "Agora") 200L else 10_000L)
                return "$texto.mp3"
            }
        }
        val prefetch = PrefetchDeParagrafos(
            backgroundScope,
            PrefetchDeParagrafos.Callbacks(
                paragrafos = { listOf(Paragrafo("Agora", 0, 0), Paragrafo("Depois", 6, 0)) },
                vozEMotorAtuais = { vozTeste to motorTeste },
                ritmoAtual = { 100 },
                usaPipelineDeOracoes = { false },
                criarSintetizador = { sintetizador },
            ),
            StandardTestDispatcher(testScheduler),
        )
        prefetch.agendar(0)
        testScheduler.runCurrent()
        prefetch.concluirNaVirada(0, motorTeste, vozTeste, 100, "Agora")
        assertEquals(200L, testScheduler.currentTime - tempoInicial)
        assertEquals("Agora.mp3", prefetch.buscar(0, vozTeste, 100, "Agora".hashCode())?.path)
        assertFalse(prefetch.ativo())
    }
}
