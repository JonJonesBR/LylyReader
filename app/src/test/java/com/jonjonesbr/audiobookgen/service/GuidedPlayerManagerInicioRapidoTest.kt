package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.player.MediaPlayerEngineImpl
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.VocabularioDoLivro
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import com.jonjonesbr.audiobookgen.util.SynthesisWakeLock
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalCoroutinesApi::class)
class GuidedPlayerManagerInicioRapidoTest {

    private lateinit var testDispatcher: TestDispatcher
    private val createdManagers = mutableListOf<GuidedPlayerManager>()
    private val createdScopes = mutableListOf<CoroutineScope>()
    private val tempFiles = mutableListOf<File>()
    private lateinit var lastCompletionListener: () -> Unit

    private val f1 = "Primeira frase longa do parágrafo para iniciar a reprodução rapidamente no Edge TTS."
    private val f2 = "Segunda frase igualmente extensa para compor o restante do parágrafo sem buracos " +
        "na fala contínua durante a leitura guiada."
    private val paragrafoLongo = "$f1 $f2"

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)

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
        every { anyConstructed<MediaPlayerEngineImpl>().getCurrentPosition() } returns 500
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

    private fun tempAudio(nome: String): File =
        File.createTempFile(nome, ".mp3").also { tempFiles.add(it) }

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
        while (!condicao()) {
            testDispatcher.scheduler.runCurrent()
            if (System.currentTimeMillis() > limite) {
                throw AssertionError("Condição não satisfeita em ${timeoutMs}ms")
            }
            Thread.sleep(10)
        }
    }

    @Test
    fun edgeTocaPrimeiraFraseAntesDeRestanteTerminarEMantemDestaqueNoMesmoParagrafo() {
        val audio1 = tempAudio("edge-p1-")
        val audio2 = tempAudio("edge-p2-")
        val audioOutro = tempAudio("edge-p3-")
        val restanteLiberado = CompletableDeferred<String?>()
        val tocouArquivos = mutableListOf<File>()

        every { anyConstructed<MediaPlayerEngineImpl>().play(any(), any()) } answers {
            tocouArquivos += firstArg<File>()
        }

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns audio1.absolutePath
        coEvery { synthesizer.synthesize(f2, any(), 100) } coAnswers { restanteLiberado.await() }
        coEvery { synthesizer.synthesize("Parágrafo seguinte.", any(), 100) } returns audioOutro.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(
            listOf(
                Paragrafo(paragrafoLongo, 0, 0),
                Paragrafo("Parágrafo seguinte.", paragrafoLongo.length + 1, 0)
            )
        )

        manager.play(0)

        // 1ª frase começa a tocar imediatamente enquanto o restante ainda está bloqueado sintetizando
        aguardar { tocouArquivos.size == 1 && manager.state.value.isPlaying }
        assertEquals(audio1, tocouArquivos[0])
        assertEquals(0, manager.state.value.index)
        assertFalse(restanteLiberado.isCompleted)

        // Progresso durante a 1ª frase fica mapeado dentro da fração da 1ª frase (não pula pra 50%)
        testDispatcher.scheduler.advanceTimeBy(100)
        val pctParte1 = manager.state.value.progressPct
        assertTrue(pctParte1 > 0f && pctParte1 < 0.5f)

        // Fim do áudio da 1ª frase + libera restante: destaque continua no índice 0 (sem avançar ainda!)
        lastCompletionListener()
        testDispatcher.scheduler.advanceTimeBy(1_500)
        assertEquals(0, manager.state.value.index)

        restanteLiberado.complete(audio2.absolutePath)
        aguardar { tocouArquivos.size == 2 }
        assertEquals(audio2, tocouArquivos[1])
        assertEquals(0, manager.state.value.index)
        assertTrue(manager.state.value.isPlaying)

        // Progresso durante o restante segue dentro do mesmo parágrafo (acima do início do restante)
        testDispatcher.scheduler.advanceTimeBy(100)
        assertTrue(manager.state.value.progressPct >= f1.length.toFloat() / paragrafoLongo.length)

        // Só após terminar o restante e a pausa final é que avança ao parágrafo seguinte
        lastCompletionListener()
        testDispatcher.scheduler.advanceTimeBy(2_000)
        aguardar { manager.state.value.index == 1 }
    }

    @Test
    fun diagnosticoSeparaViradaAutomaticaPausaESaltoManual() {
        val eventos = mutableListOf<Map<String, Any?>>()
        mockkObject(DiagnosticoSintese)
        every { DiagnosticoSintese.ativo(any()) } returns true
        every { DiagnosticoSintese.registrar(any(), any(), *anyVararg()) } just Runs
        every { DiagnosticoSintese.registrarCampos(any(), "guiada.transicao", any()) } answers {
            eventos += thirdArg<List<Pair<String, Any?>>>().toMap()
        }

        val audio = tempAudio("transicoes-")
        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(any(), any(), 100) } returns audio.absolutePath
        every { TtsSynthesizer.para("android", any(), any(), any(), any()) } returns synthesizer
        val manager = createManager("android", "android::pkg::pt-BR")
        manager.setParagraphs(
            listOf("Primeiro.", "Segundo.", "Terceiro.", "Quarto.").map { Paragrafo(it, 0, 0) },
            (0..3).map { Capitulo("Capítulo sintético", it, it) }
        )

        manager.play(0)
        aguardar { manager.state.value.let { it.index == 0 && it.isPlaying } }
        assertEquals(listOf("primeira"), eventos.map { it["tipo"] })

        lastCompletionListener()
        testDispatcher.scheduler.advanceTimeBy(2_000)
        aguardar { manager.state.value.let { it.index == 1 && it.isPlaying } }
        assertEquals(listOf("primeira", "capitulo"), eventos.map { it["tipo"] })
        assertTrue((eventos.last()["pausa_ms"] as Int) > 0)
        assertEquals(setOf("tipo", "intervalo_ms", "pausa_ms", "excesso_ms", "origem"), eventos.last().keys)

        lastCompletionListener()
        manager.pause()
        testDispatcher.scheduler.advanceTimeBy(2_000)
        assertEquals(1, manager.state.value.index)
        manager.resume()
        aguardar { manager.state.value.let { it.index == 2 && it.isPlaying } }
        assertEquals(listOf("primeira", "capitulo"), eventos.map { it["tipo"] })

        manager.play(3, saltoDeCapitulo = true)
        aguardar { manager.state.value.let { it.index == 3 && it.isPlaying } }
        assertEquals(listOf("primeira", "capitulo", "salto_capitulo"), eventos.map { it["tipo"] })
        assertFalse(eventos.last().containsKey("excesso_ms"))
    }

    @Test
    fun pularOuPararNoMeioCancelaSinteseDoRestante() {
        val audio1 = tempAudio("edge-cancel-1-")
        val audioOutro = tempAudio("edge-cancel-2-")
        val restanteIniciado = CompletableDeferred<Unit>()
        val restanteCancelado = AtomicBoolean(false)
        val restanteTravado = CompletableDeferred<String?>()
        val tocouArquivos = mutableListOf<File>()

        every { anyConstructed<MediaPlayerEngineImpl>().play(any(), any()) } answers {
            tocouArquivos += firstArg<File>()
        }

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns audio1.absolutePath
        coEvery { synthesizer.synthesize(f2, any(), 100) } coAnswers {
            restanteIniciado.complete(Unit)
            try {
                restanteTravado.await()
            } catch (e: CancellationException) {
                restanteCancelado.set(true)
                throw e
            }
        }
        coEvery { synthesizer.synthesize("Outro parágrafo.", any(), 100) } returns audioOutro.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(
            listOf(
                Paragrafo(paragrafoLongo, 0, 0),
                Paragrafo("Outro parágrafo.", paragrafoLongo.length + 1, 1)
            )
        )

        manager.play(0)
        aguardar { tocouArquivos.size == 1 && restanteIniciado.isCompleted }

        // Pulo para o próximo parágrafo (ou mudança de capítulo) deve cancelar a síntese do restante
        manager.next()
        aguardar { restanteCancelado.get() && tocouArquivos.size == 2 }
        assertEquals(audioOutro, tocouArquivos[1])
        assertEquals(1, manager.state.value.index)
    }

    @Test
    fun motorNaoEdgeNaoUsaInicioRapido() {
        val audioInteiro = tempAudio("android-full-")
        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(paragrafoLongo, any(), 100) } returns audioInteiro.absolutePath
        every { TtsSynthesizer.para("android", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("android", "android::pkg::pt-BR")
        manager.setParagraphs(listOf(Paragrafo(paragrafoLongo, 0, 0)))

        manager.play(0)
        aguardar { manager.state.value.isPlaying }

        coVerify(exactly = 1) { synthesizer.synthesize(paragrafoLongo, "android::pkg::pt-BR", 100) }
        coVerify(exactly = 0) { synthesizer.synthesize(f1, any(), any()) }
    }

    @Test
    fun falhaNoRestantePublicaErroENaoAvancaParaProximoParagrafo() {
        val audio1 = tempAudio("edge-err-1-")
        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns audio1.absolutePath
        coEvery { synthesizer.synthesize(f2, any(), 100) } returns null
        every { synthesizer.ultimoErro() } returns "timeout simulado"
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(
            listOf(
                Paragrafo(paragrafoLongo, 0, 0),
                Paragrafo("Próximo.", paragrafoLongo.length + 1, 0)
            )
        )

        manager.play(0)
        aguardar { manager.state.value.isPlaying }
        lastCompletionListener()
        testDispatcher.scheduler.advanceTimeBy(1_500)

        aguardar { manager.state.value.error != null }
        assertNotNull(manager.state.value.error)
        assertFalse(manager.state.value.isPlaying)
        assertEquals(0, manager.state.value.index)
        assertFalse(manager.modoOracoesParaTeste())
    }

    @Test
    fun falhaNaPrimeiraFraseResetaModoOracoesENaoIniciaRestante() {
        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns null
        every { synthesizer.ultimoErro() } returns "erro simulado na abertura"
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(listOf(Paragrafo(paragrafoLongo, 0, 0)))

        manager.play(0)
        aguardar { manager.state.value.error != null }

        assertFalse(manager.state.value.isPlaying)
        assertFalse(manager.modoOracoesParaTeste())
        coVerify(exactly = 0) { synthesizer.synthesize(f2, any(), any()) }
    }

    @Test
    fun pauseEResumeNaTransicaoSeguraRestanteERemoveTemporarioDaPrimeiraFrase() {
        val audio1 = tempAudio("edge-pause-1-")
        val audio2 = tempAudio("edge-pause-2-")
        val audioOutro = tempAudio("edge-pause-next-")
        val restanteLiberado = CompletableDeferred<String?>()
        val tocouArquivos = mutableListOf<File>()

        every { anyConstructed<MediaPlayerEngineImpl>().play(any(), any()) } answers {
            tocouArquivos += firstArg<File>()
        }

        val synthesizer = mockk<TtsSynthesizer>(relaxed = true)
        coEvery { synthesizer.synthesize(f1, any(), 100) } returns audio1.absolutePath
        coEvery { synthesizer.synthesize(f2, any(), 100) } coAnswers { restanteLiberado.await() }
        coEvery { synthesizer.synthesize("Outro parágrafo.", any(), 100) } returns audioOutro.absolutePath
        every { TtsSynthesizer.para("edge", any(), any(), any(), any()) } returns synthesizer

        val manager = createManager("edge", "pt-BR-ThalitaMultilingualNeural")
        manager.setParagraphs(
            listOf(
                Paragrafo(paragrafoLongo, 0, 0),
                Paragrafo("Outro parágrafo.", paragrafoLongo.length + 1, 1)
            )
        )

        manager.play(0)
        aguardar { tocouArquivos.size == 1 && manager.state.value.isPlaying }
        assertTrue(audio1.exists())

        lastCompletionListener()
        manager.pause()
        restanteLiberado.complete(audio2.absolutePath)
        testDispatcher.scheduler.advanceTimeBy(2_000)
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, tocouArquivos.size)
        assertFalse(manager.state.value.isPlaying)

        manager.resume()
        testDispatcher.scheduler.advanceTimeBy(500)
        aguardar { tocouArquivos.size == 2 }
        assertEquals(audio2, tocouArquivos[1])
        assertFalse(audio1.exists())

        lastCompletionListener()
        testDispatcher.scheduler.advanceTimeBy(2_000)
        aguardar { manager.state.value.index == 1 }
        assertFalse(manager.modoOracoesParaTeste())
    }
}
