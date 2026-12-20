package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Cobre publicação atômica em Downloads via MediaStore sem deixar itens pendentes fantasmas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PublicacaoDownloadsTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val uriInserida = Uri.parse("content://downloads/public_downloads/42")

    private class PortaFalsa(
        private val aoInserir: (ContentValues) -> Uri?,
        private val aoAbrir: (Uri) -> OutputStream?,
        private val aoPublicar: (Uri, ContentValues) -> Int,
        private val aoRemover: (Uri) -> Int
    ) : PortaDownloadsMediaStore {
        val eventos = mutableListOf<String>()
        var insercoes = 0
        var aberturas = 0
        var publicacoes = 0
        var remocoes = 0
        var ultimoUpdate: ContentValues? = null

        override fun inserir(values: ContentValues): Uri? {
            insercoes++
            eventos.add("inserir")
            return aoInserir(values)
        }

        override fun abrirSaida(uri: Uri): OutputStream? {
            aberturas++
            eventos.add("abrir")
            return aoAbrir(uri)
        }

        override fun publicar(uri: Uri, values: ContentValues): Int {
            publicacoes++
            ultimoUpdate = values
            eventos.add("publicar")
            return aoPublicar(uri, values)
        }

        override fun remover(uri: Uri): Int {
            remocoes++
            eventos.add("remover")
            return aoRemover(uri)
        }
    }

    private fun arquivoMp3(bytes: ByteArray = "audio-sintetico".toByteArray()) =
        pasta.newFile("livro.mp3").apply { writeBytes(bytes) }

    @Test
    fun `sucesso fecha stream antes de publicar com uma atualizacao e zero exclusoes`() {
        val conteudo = "conteudo-mp3-valido".toByteArray()
        val origem = arquivoMp3(conteudo)
        val destino = ByteArrayOutputStream()
        lateinit var porta: PortaFalsa
        porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = {
                object : OutputStream() {
                    override fun write(b: Int) = destino.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) = destino.write(b, off, len)
                    override fun close() {
                        porta.eventos.add("fechar")
                        super.close()
                    }
                }
            },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        val uri = publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)

        assertEquals(uriInserida, uri)
        assertEquals(listOf("inserir", "abrir", "fechar", "publicar"), porta.eventos)
        assertEquals(1, porta.publicacoes)
        assertEquals(0, porta.remocoes)
        assertEquals(0, porta.ultimoUpdate?.getAsInteger(MediaStore.Downloads.IS_PENDING))
        assertArrayEquals(conteudo, destino.toByteArray())
        assertArrayEquals(conteudo, origem.readBytes())
    }

    @Test
    fun `insert nulo retorna null sem abrir publicar ou remover`() {
        val origem = arquivoMp3()
        val porta = PortaFalsa(
            aoInserir = { null },
            aoAbrir = { error("não deveria abrir") },
            aoPublicar = { _, _ -> error("não deveria publicar") },
            aoRemover = { error("não deveria remover") }
        )

        val uri = publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)

        assertNull(uri)
        assertEquals(0, porta.aberturas)
        assertEquals(0, porta.publicacoes)
        assertEquals(0, porta.remocoes)
    }

    @Test
    fun `abertura nula lanca IOException e remove uma vez`() {
        val origem = arquivoMp3()
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = { null },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        assertThrows(IOException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(0, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `abertura lancando preserva erro e remove uma vez`() {
        val origem = arquivoMp3()
        val erroOriginal = SecurityException("permissão negada")
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = { throw erroOriginal },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        val lancado = assertThrows(SecurityException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(erroOriginal, lancado)
        assertEquals(0, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `escrita curta com IOException remove uma vez sem publicar`() {
        val origem = arquivoMp3()
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = {
                object : OutputStream() {
                    override fun write(b: Int) {
                        throw IOException("disco cheio")
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        throw IOException("disco cheio")
                    }
                }
            },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        assertThrows(IOException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(0, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `falha no close remove uma vez sem publicar`() {
        val origem = arquivoMp3()
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = {
                object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun close() {
                        throw IOException("falha ao fechar")
                    }
                }
            },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        assertThrows(IOException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(0, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `update zero lanca IOException e remove uma vez`() {
        val origem = arquivoMp3()
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = { ByteArrayOutputStream() },
            aoPublicar = { _, _ -> 0 },
            aoRemover = { 1 }
        )

        assertThrows(IOException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(1, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `excecao em delete nao mascara erro primario`() {
        val origem = arquivoMp3()
        val erroPrimario = IOException("erro de escrita")
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = {
                object : OutputStream() {
                    override fun write(b: Int) = throw erroPrimario
                    override fun write(b: ByteArray, off: Int, len: Int) = throw erroPrimario
                }
            },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { throw SecurityException("delete recusado") }
        )

        val lancado = assertThrows(IOException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3)
        }

        assertEquals(erroPrimario, lancado)
        assertEquals(1, porta.remocoes)
    }

    @Test
    fun `cancelamento antes de publicar propaga CancellationException e remove item`() {
        val origem = arquivoMp3()
        var chamadas = 0
        val porta = PortaFalsa(
            aoInserir = { uriInserida },
            aoAbrir = { ByteArrayOutputStream() },
            aoPublicar = { _, _ -> 1 },
            aoRemover = { 1 }
        )

        assertThrows(CancellationException::class.java) {
            publicarNoMediaStore(porta, origem, "livro.mp3", MIME_MP3) {
                chamadas++
                if (chamadas >= 2) throw CancellationException("cancelado")
            }
        }

        assertEquals(0, porta.publicacoes)
        assertEquals(1, porta.remocoes)
    }
}
