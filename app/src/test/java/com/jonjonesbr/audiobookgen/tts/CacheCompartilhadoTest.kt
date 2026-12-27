package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CacheCompartilhadoTest {
    @get:Rule val pasta = TemporaryFolder()

    private val voz = "phonon-ptbr-isadora"
    private val texto = "Uma frase."
    private val guiada = AcabamentoAudio.modoNaLeitura()
    private val audio = SilentWav.bytes(900, sampleRate = 1_000).also { wav ->
        // Fala baixa entre duas pausas de 300 ms. Cada amostra dura 1 ms.
        val pcm = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 300 until 600) pcm.putShort(44 + 2 * i, 500)
    }

    private fun contexto(volume: Boolean = false): Context {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getBoolean("acabamento_audio", false) } returns volume
        val contexto = mockk<Context>()
        every { contexto.applicationContext } returns contexto
        every { contexto.cacheDir } returns pasta.root
        every { contexto.getSharedPreferences(any(), any()) } returns prefs
        return contexto
    }

    @Test
    fun guiadaPrimeiroPreservaPausasOriginaisParaConversao() = runTest {
        val ctx = contexto()
        val leitura = requireNotNull(TtsChunkCache.getOrSynthesize(ctx, voz, 100, texto, guiada) {
            it.writeBytes(audio)
            true
        })
        assertTrue(leitura.length() < audio.size)
        val saida = pasta.newFile()
        assertTrue(TtsChunkCache.synthesizeSync(ctx, voz, 100, texto, saida) { error("Síntese duplicada") })
        assertArrayEquals(audio, saida.readBytes())
        assertEquals(audio.size + leitura.length(), TtsChunkCache.tamanhoBytes(ctx))

        // Só o original saiu pelo teto. A guiada continua com sua cópia pronta.
        val original = TtsChunkCache.file(ctx, voz, 100, texto)
        assertTrue(original.setLastModified(1L))
        assertEquals(1, TtsChunkCache.aparar(ctx, audio.size.toLong()))
        assertFalse(original.exists())
        assertEquals(leitura, TtsChunkCache.getOrSynthesize(ctx, voz, 100, texto, guiada) {
            error("Cópia da guiada ainda disponível")
        })
    }

    @Test
    fun conversaoPrimeiroAjustaVolumeSoNaSaidaSemContaminarOriginal() = runTest {
        val ctx = contexto(volume = true)
        val saida = pasta.newFile()
        assertTrue(TtsChunkCache.synthesizeSync(ctx, voz, 100, texto, saida) {
            it.writeBytes(audio)
            true
        })
        assertEquals(audio.size.toLong(), saida.length())
        assertFalse(audio.contentEquals(saida.readBytes()))
        val leitura = requireNotNull(TtsChunkCache.getOrSynthesize(ctx, voz, 100, texto, guiada) {
            error("Síntese duplicada")
        })
        assertTrue(leitura.length() < saida.length())
        assertArrayEquals(audio, TtsChunkCache.file(ctx, voz, 100, texto).readBytes())
        assertEquals(audio.size + leitura.length(), TtsChunkCache.tamanhoBytes(ctx))
    }

    @Test
    fun ajustesDiferentesNaoReutilizamOOriginalDoPocket() = runTest {
        val ctx = contexto()
        val pocket = "pocket-ptbr-rafael"
        val ajustes = AjustesSintese(4, 7)
        val saida = pasta.newFile()
        var chamadas = 0
        fun sintetizar(arquivo: File): Boolean {
            chamadas++
            arquivo.writeBytes(audio)
            return true
        }
        requireNotNull(TtsChunkCache.getOrSynthesize(ctx, pocket, 100, texto, guiada, ajustes) { sintetizar(it) })
        for (opcao in listOf(ajustes, ajustes.copy(passos = 5), ajustes.copy(expressividade = 8))) {
            assertTrue(TtsChunkCache.synthesizeSync(ctx, pocket, 100, texto, saida, opcao, ::sintetizar))
        }
        assertEquals(3, chamadas)
    }

    @Test
    fun pedidoDoOriginalDuranteAGuiadaEsperaOMesmoProdutor() = runTest {
        val ctx = contexto()
        val iniciou = CompletableDeferred<Unit>()
        val liberar = CompletableDeferred<Unit>()
        val leitura = async {
            TtsChunkCache.getOrSynthesize(ctx, voz, 100, texto, guiada) {
                iniciou.complete(Unit)
                liberar.await()
                it.writeBytes(audio)
                true
            }
        }
        iniciou.await()
        val original = async {
            TtsChunkCache.getOrSynthesize(ctx, voz, 100, texto) { error("Síntese concorrente") }
        }
        yield()
        assertFalse(original.isCompleted)
        liberar.complete(Unit)
        assertArrayEquals(audio, requireNotNull(original.await()).readBytes())
        assertTrue(requireNotNull(leitura.await()).length() < audio.size)
    }
}
