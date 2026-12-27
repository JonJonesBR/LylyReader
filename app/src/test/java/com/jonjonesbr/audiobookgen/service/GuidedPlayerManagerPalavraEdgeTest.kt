package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.player.MediaPlayerEngineImpl
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.VocabularioDoLivro
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.SynthesisWakeLock
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("MagicNumber")
class GuidedPlayerManagerPalavraEdgeTest {

    private lateinit var testDispatcher: TestDispatcher
    private val createdManagers = mutableListOf<GuidedPlayerManager>()
    private val createdScopes = mutableListOf<CoroutineScope>()
    private val tempFiles = mutableListOf<File>()
    private lateinit var lastCompletionListener: () -> Unit
    private val posAtualMs = AtomicInteger(0)

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        posAtualMs.set(0)

        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 1_000L
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0

        mockkConstructor(AppPrefs::class)
        every { anyConstructed<AppPrefs>().guidedSpeedMult } returns 1.0f
        every { anyConstructed<AppPrefs>().estiloDeRitmo } returns EstiloDeRitmo.FLUIDA
        every { anyConstructed<AppPrefs>().ritmo } returns 100
        every { anyConstructed<AppPrefs>().posicaoLeitura(any(), any()) } returns -1
        every { anyConstructed<AppPrefs>().salvarPosicaoLeitura(any(), any(), any()) } just Runs
        every { anyConstructed<AppPrefs>().vozesPersonagensAtivas(any()) } returns true

        val completionSlot = slot<() -> Unit>()
        mockkConstructor(MediaPlayerEngineImpl::class)
        every { anyConstructed<MediaPlayerEngineImpl>().setErrorListener(any()) } just Runs
        every {
            anyConstructed<MediaPlayerEngineImpl>().setCompletionListener(capture(completionSlot))
        } answers { lastCompletionListener = completionSlot.captured }
        every { anyConstructed<MediaPlayerEngineImpl>().play(any(), any()) } just Runs
        every { anyConstructed<MediaPlayerEngineImpl>().pause() } just Runs
        every { anyConstructed<MediaPlayerEngineImpl>().resume() } just Runs
        every { anyConstructed<MediaPlayerEngineImpl>().stop() } just Runs
        every { anyConstructed<MediaPlayerEngineImpl>().release() } just Runs
        every { anyConstructed<MediaPlayerEngineImpl>().isPlaying() } returns true
        every { anyConstructed<MediaPlayerEngineImpl>().getCurrentPosition() } answers { posAtualMs.get() }
        every { anyConstructed<MediaPlayerEngineImpl>().getDuration() } returns 1_000
        every { anyConstructed<MediaPlayerEngineImpl>().setVolume(any()) } just Runs

        mockkObject(
            StatsStore, CrashLogWriter, SynthesisWakeLock,
            GuidedBookPrefsStore, GuidedBookAudioStore, VocabularioDoLivro
        )
        every { StatsStore.registrarLivroConcluido(any(), any()) } just Runs
        every { StatsStore.registrarMinutosOuvidos(any(), any()) } just Runs
        every { CrashLogWriter.log(any(), any(), any(), any()) } just Runs
        every { SynthesisWakeLock.acquire(any()) } just Runs
        every { SynthesisWakeLock.release() } just Runs
        every { GuidedBookPrefsStore.load(any(), any()) } returns null
        every { GuidedBookPrefsStore.save(any(), any(), any(), any(), any()) } just Runs
        every { GuidedBookAudioStore.load(any(), any()) } returns null
        every { GuidedBookAudioStore.save(any(), any(), any()) } just Runs
        every { VocabularioDoLivro.registrar(any(), any(), any()) } just Runs

        mockkObject(GuidedReadingService.Companion)
        every { GuidedReadingService.ativo } returns true
        mockkObject(TtsSynthesizer.Companion)
    }

    @After
    fun tearDown() {
        createdManagers.forEach {
            runCatching {
                it.stop()
                it.release()
            }
        }
        val limiteMs = System.currentTimeMillis() + 2_000L
        while (createdScopes.any { it.coroutineContext[Job]?.isCompleted == false } &&
            System.currentTimeMillis() < limiteMs
        ) {
            testDispatcher.scheduler.runCurrent()
            Thread.sleep(10)
        }
        createdManagers.clear()
        createdScopes.clear()
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
        GuidedPlaybackBridge.manager?.let { GuidedPlaybackBridge.deactivate(it) }
        GuidedPlaybackBridge.activeState.value = null
        SleepTimerManager.cancel()
        unmockkAll()
        Dispatchers.resetMain()
    }

    private fun tempAudioComPalavras(nome: String, palavrasJson: String?): File {
        val audio = File.createTempFile(nome, ".mp3").also { tempFiles.add(it) }
        if (palavrasJson != null) {
            val sidecar = File("${audio.absolutePath}.words.json").also { tempFiles.add(it) }
            sidecar.writeText(palavrasJson, Charsets.UTF_8)
        }
        return audio
    }

    private fun createManager(motor: String, voz: String): GuidedPlayerManager {
        every { anyConstructed<AppPrefs>().motorTts } returns motor
        every { anyConstructed<AppPrefs>().vozSelecionada } returns voz
        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.erro_guiada_trecho_nao_tocou) } returns "Falha no player"
        val pythonUseCase = mockk<PythonEngineUseCase>(relaxed = true)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher).also { createdScopes.add(it) }
        return GuidedPlayerManager(context, pythonUseCase, scope).also { createdManagers.add(it) }
    }

    private fun aguardar(timeoutMs: Long = 3_000L, condicao: () -> Boolean) {
        val limite = System.currentTimeMillis() + timeoutMs
        testDispatcher.scheduler.runCurrent()
        while (!condicao()) {
            if (System.currentTimeMillis() > limite) {
                throw AssertionError("Condição não satisfeita em ${timeoutMs}ms")
            }
            Thread.sleep(10)
            testDispatcher.scheduler.advanceTimeBy(50)
            testDispatcher.scheduler.runCurrent()
        }
    }

    @Test
    fun edgeAtualizaPalavraAtualDuranteReproducaoEVoltaANullAoPararOuTrocar() {
        val texto0 = "Olá mundo tranquilo"
        val texto1 = "Segundo parágrafo."
        val audio0 = tempAudioComPalavras(
            "edge-wb-0-",
            """
            [
              {"inicio_ms": 100, "fim_ms": 300, "texto": "Olá"},
              {"inicio_ms": 350, "fim_ms": 600, "texto": "mundo"},
              {"inicio_ms": 750, "fim_ms": 950, "texto": "tranquilo"}
            ]
            """.trimIndent()
        )
        val audio1 = tempAudioComPalavras("edge-wb-1-", null)

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(texto0, any(), 100) } returns audio0.absolutePath
        coEvery { synthesizer.synthesize(texto1, any(), 100) } returns audio1.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(listOf(Paragrafo(texto0, 0, 0), Paragrafo(texto1, 20, 0)))

        posAtualMs.set(150)
        manager.play(0)
        aguardar { manager.state.value.isPlaying && manager.state.value.palavraAtual != null }
        assertEquals("Olá", texto0.substring(manager.state.value.palavraAtual!!))

        posAtualMs.set(420)
        testDispatcher.scheduler.advanceTimeBy(60)
        testDispatcher.scheduler.runCurrent()
        assertEquals("mundo", texto0.substring(manager.state.value.palavraAtual!!))

        // Ao pausar, palavraAtual volta para null (sem destaque preso com progressPct == 0f)
        manager.pause()
        assertNull(manager.state.value.palavraAtual)
        manager.resume()
        testDispatcher.scheduler.advanceTimeBy(60)
        testDispatcher.scheduler.runCurrent()
        assertEquals("mundo", texto0.substring(manager.state.value.palavraAtual!!))

        // Ao concluir o áudio, palavraAtual volta para null antes do próximo parágrafo
        lastCompletionListener()
        assertNull(manager.state.value.palavraAtual)

        // Degrada graciosamente quando o próximo parágrafo não tem sidecar .words.json
        testDispatcher.scheduler.advanceTimeBy(2_000)
        aguardar { manager.state.value.index == 1 && manager.state.value.isPlaying }
        assertNull(manager.state.value.palavraAtual)

        manager.stop()
        assertNull(manager.state.value.palavraAtual)
    }

    @Test
    fun edgeInicioRapidoE1aMapeiaSegundaParteComDeslocamentoNoParagrafo() {
        val f1 = "Primeira frase longa do parágrafo para iniciar a reprodução rapidamente no Edge."
        val f2 = "Segunda frase igualmente extensa e bem detalhada para ultrapassar o piso da E1a " +
            "e validar os offsets deslocados na parte final."
        val paragrafo = "$f1 $f2"
        val audio1 = tempAudioComPalavras(
            "edge-e1a-1-",
            """[{"inicio_ms": 50, "fim_ms": 400, "texto": "Primeira"}]"""
        )
        val audio2 = tempAudioComPalavras(
            "edge-e1a-2-",
            """[{"inicio_ms": 100, "fim_ms": 500, "texto": "Segunda"}]"""
        )

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns audio1.absolutePath
        coEvery { synthesizer.synthesize(f2, any(), 100) } returns audio2.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(listOf(Paragrafo(paragrafo, 0, 0)))

        posAtualMs.set(120)
        manager.play(0)
        aguardar { manager.state.value.isPlaying && manager.state.value.palavraAtual != null }
        assertEquals("Primeira", paragrafo.substring(manager.state.value.palavraAtual!!))

        lastCompletionListener()
        posAtualMs.set(200)
        testDispatcher.scheduler.advanceTimeBy(2_000)
        aguardar {
            manager.state.value.palavraAtual != null &&
                paragrafo.substring(manager.state.value.palavraAtual!!) == "Segunda"
        }
        assertEquals(paragrafo.indexOf("Segunda"), manager.state.value.palavraAtual!!.first)
    }

    @Test
    fun motorNaoEdgeMantemPalavraAtualNullMesmoComSidecar() {
        val texto = "Olá mundo"
        val audio = tempAudioComPalavras(
            "android-wb-",
            """[{"inicio_ms": 0, "fim_ms": 400, "texto": "Olá"}]"""
        )

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(texto, any(), 100) } returns audio.absolutePath
        every { TtsSynthesizer.para("android", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("android", "android::pkg::pt-BR")
        manager.setParagraphs(listOf(Paragrafo(texto, 0, 0)))

        posAtualMs.set(150)
        manager.play(0)
        aguardar { manager.state.value.isPlaying }
        testDispatcher.scheduler.advanceTimeBy(100)
        testDispatcher.scheduler.runCurrent()

        assertNull(manager.state.value.palavraAtual)
    }

    @Test
    fun retomadaSintetizaSoORestanteEMantemAPalavraNoTextoOriginalMesmoAoPausar() {
        val antes = "O começo já passou. "
        val resto = "Olá mundo."
        val audio = tempAudioComPalavras(
            "edge-frase-",
            """[{"inicio_ms":100,"fim_ms":300,"texto":"Olá"}]"""
        )
        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(resto, any(), 100) } returns audio.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer
        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(listOf(Paragrafo(antes + resto, 0, 0)))
        posAtualMs.set(150)
        manager.play(0, inicioFrase = antes.length)
        aguardar { manager.state.value.palavraAtual != null }
        assertEquals("Olá", (antes + resto).substring(manager.state.value.palavraAtual!!))
        manager.pause()
        assertEquals(antes.length, manager.caractereNarrado)
        assertEquals((antes.length + 0.15f * resto.length) / (antes + resto).length, manager.progressoDoNarrado, 0.001f)
    }
}
