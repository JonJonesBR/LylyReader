package com.jonjonesbr.audiobookgen.data

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ResolutorAudioDoLivroTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun semVinculoQuandoCaminhoNuloOuVazio(): Unit = runBlocking {
        val nulo = ResolutorAudioDoLivro.resolverCaminho(null, { null }, { false })
        val vazio = ResolutorAudioDoLivro.resolverCaminho("   ", { null }, { false })
        assertEquals(EstadoAudioDoLivro.SemVinculo, nulo)
        assertEquals(EstadoAudioDoLivro.SemVinculo, vazio)
        assertNull(nulo.caminhoDisponivel())
    }

    @Test
    fun arquivoLocalExistenteEAusente(): Unit = runBlocking {
        val ok = ResolutorAudioDoLivro.resolverCaminho("/tmp/a.mp3", { null }, { true })
        val falta = ResolutorAudioDoLivro.resolverCaminho("/tmp/b.mp3", { null }, { false })
        assertEquals(EstadoAudioDoLivro.Disponivel("/tmp/a.mp3"), ok)
        assertEquals("/tmp/a.mp3", ok.caminhoDisponivel())
        assertEquals(EstadoAudioDoLivro.Ausente("/tmp/b.mp3"), falta)
        assertNull(falta.caminhoDisponivel())
    }

    @Test
    fun uriValidaAbreEFechaDescritor(): Unit = runBlocking {
        val arquivo = tmp.newFile("audio.mp3")
        val pfd = ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY)
        val estado = ResolutorAudioDoLivro.resolverCaminho(
            mp3 = "content://com.exemplo/audio/1",
            abrirDescritor = { pfd },
            arquivoExiste = { false },
        )
        assertEquals(EstadoAudioDoLivro.Disponivel("content://com.exemplo/audio/1"), estado)
        assertTrue(pfd.fileDescriptor.valid().not())
    }

    @Test
    fun uriNulaOuFileNotFoundRetornaAusente(): Unit = runBlocking {
        val nula = ResolutorAudioDoLivro.resolverCaminho("content://x/1", { null }, { false })
        val falta = ResolutorAudioDoLivro.resolverCaminho(
            "content://x/2",
            { throw FileNotFoundException("removido") },
            { false },
        )
        assertEquals(EstadoAudioDoLivro.Ausente("content://x/1"), nula)
        assertEquals(EstadoAudioDoLivro.Ausente("content://x/2"), falta)
    }

    @Test
    fun uriRevogadaOuFalhaTemporariaRetornaAcessoIndisponivel(): Unit = runBlocking {
        val revogada = ResolutorAudioDoLivro.resolverCaminho(
            "content://x/rev",
            { throw SecurityException("sem permissão") },
            { false },
        )
        val io = ResolutorAudioDoLivro.resolverCaminho(
            "content://x/io",
            { throw IOException("provedor indisponível") },
            { false },
        )
        assertEquals(EstadoAudioDoLivro.AcessoIndisponivel("content://x/rev"), revogada)
        assertEquals(EstadoAudioDoLivro.AcessoIndisponivel("content://x/io"), io)
        assertNull(revogada.caminhoDisponivel())
    }

    @Test
    fun naoCapturaCancellationExceptionComoAusencia(): Unit = runBlocking {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ResolutorAudioDoLivro.resolverCaminho(
                    "content://x/cancel",
                    { throw CancellationException("cancelado") },
                    { false },
                )
            }
        }
        Unit
    }

    @Test
    fun provedorLentoRodaForaDaThreadChamadora(): Unit = runBlocking {
        val threadChamadora = Thread.currentThread()
        val threadProvedor = AtomicReference<Thread>()
        val entrou = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        val arquivo = File(tmp.root, "lento.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val tarefa = async(Dispatchers.Default) {
            ResolutorAudioDoLivro.resolverCaminho(
                mp3 = "content://x/lento",
                abrirDescritor = {
                    threadProvedor.set(Thread.currentThread())
                    entrou.countDown()
                    liberar.await(5, TimeUnit.SECONDS)
                    ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY)
                },
                arquivoExiste = { false },
            )
        }

        assertTrue(entrou.await(5, TimeUnit.SECONDS))
        assertNotEquals(threadChamadora, threadProvedor.get())
        liberar.countDown()
        assertEquals(EstadoAudioDoLivro.Disponivel("content://x/lento"), tarefa.await())
    }
}
