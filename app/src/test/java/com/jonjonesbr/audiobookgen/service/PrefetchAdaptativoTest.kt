package com.jonjonesbr.audiobookgen.service

import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PrefetchAdaptativoTest {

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
}
