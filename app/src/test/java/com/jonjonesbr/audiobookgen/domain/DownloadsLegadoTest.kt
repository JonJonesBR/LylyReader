package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DownloadsLegadoTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private val arquivosCriados = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = Files.createTempDirectory("downloads_legado_test").toFile()
    }

    @After
    fun tearDown() {
        arquivosCriados.forEach { it.delete() }
        tempDir.deleteRecursively()
    }

    @Test
    fun `falha de exportacao mostra o motivo traduzido e nunca o erro tecnico`() {
        val traduzida = context.getString(R.string.export_falha_criar_saf)
        assertEquals(traduzida, mensagemDaFalhaDeExportacao(context, FalhaDeExportacao(traduzida)))
        assertEquals(
            context.getString(R.string.erro_amigavel_generico),
            mensagemDaFalhaDeExportacao(context, IOException("Falha ao abrir saída em Downloads."))
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun `exportar no modo legado preserva homonimo sentinela e devolve uri real`() = runBlocking {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloadDir.mkdirs()
        val nome = "homonimo_publico_${System.nanoTime()}.mp3"
        val sentinela = "SENTINELA_ORIGINAL".toByteArray()
        val novoConteudo = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x01)
        val existente = File(downloadDir, nome).apply { writeBytes(sentinela) }
        arquivosCriados.add(existente)
        val origem = File(context.filesDir, nome).apply {
            parentFile?.mkdirs()
            writeBytes(novoConteudo)
        }
        arquivosCriados.add(origem)

        val resultado = DocumentExportUseCase(context).exportar(origem, pastaSafUri = null).getOrThrow()

        val destino = File(requireNotNull(resultado.destUri.path))
        arquivosCriados.add(destino)
        assertEquals("Downloads", resultado.nomePasta)
        assertEquals("file", resultado.destUri.scheme)
        assertNotEquals(existente.absolutePath, destino.absolutePath)
        assertTrue(destino.name.endsWith(" (1).mp3"))
        assertArrayEquals(sentinela, existente.readBytes())
        assertArrayEquals(novoConteudo, destino.readBytes())
    }

    @Test
    fun `preserva homonimo para arquivo sem extensao e para m4a`() {
        val sentinela = "SENTINELA".toByteArray()
        val conteudo = "NOVO_AUDIO".toByteArray()

        val origemSemExt = File(tempDir, "origem_sem_ext").apply { writeBytes(conteudo) }
        val destinoSemExt = File(tempDir, "livro").apply { writeBytes(sentinela) }
        val uriSemExt = copiarParaDiretorioLegado(origemSemExt, tempDir, "livro")
        val criadoSemExt = File(requireNotNull(uriSemExt.path))

        assertEquals("livro (1)", criadoSemExt.name)
        assertArrayEquals(sentinela, destinoSemExt.readBytes())
        assertArrayEquals(conteudo, criadoSemExt.readBytes())

        val origemM4a = File(tempDir, "origem.m4a").apply { writeBytes(conteudo) }
        val destinoM4a = File(tempDir, "livro.m4a").apply { writeBytes(sentinela) }
        val uriM4a = copiarParaDiretorioLegado(origemM4a, tempDir, "livro.m4a")
        val criadoM4a = File(requireNotNull(uriM4a.path))

        assertEquals("livro (1).m4a", criadoM4a.name)
        assertArrayEquals(sentinela, destinoM4a.readBytes())
        assertArrayEquals(conteudo, criadoM4a.readBytes())
    }

    @Test
    fun `duas exportacoes concorrentes reservam nomes distintos sem alterar sentinela`() = runBlocking {
        val sentinela = "ORIGINAL".toByteArray()
        val conteudoA = "EXPORTACAO_A".toByteArray()
        val conteudoB = "EXPORTACAO_B".toByteArray()
        val existente = File(tempDir, "concorrente.mp3").apply { writeBytes(sentinela) }
        val origemA = File(tempDir, "a.mp3").apply { writeBytes(conteudoA) }
        val origemB = File(tempDir, "b.mp3").apply { writeBytes(conteudoB) }

        val uris = listOf(
            async(Dispatchers.IO) { copiarParaDiretorioLegado(origemA, tempDir, "concorrente.mp3") },
            async(Dispatchers.IO) { copiarParaDiretorioLegado(origemB, tempDir, "concorrente.mp3") }
        ).awaitAll()

        val criados = uris.map { File(requireNotNull(it.path)) }
        assertEquals(2, criados.map { it.absolutePath }.toSet().size)
        assertTrue(criados.none { it.absolutePath == existente.absolutePath })
        assertArrayEquals(sentinela, existente.readBytes())
        assertEquals(
            setOf(conteudoA.toList(), conteudoB.toList()),
            criados.map { it.readBytes().toList() }.toSet()
        )
    }

    @Test
    fun `destino nao gravavel falha sem alterar arquivo no caminho`() {
        val origem = File(tempDir, "origem.mp3").apply { writeBytes("AUDIO".toByteArray()) }
        val bloqueio = File(tempDir, "nao_e_pasta").apply { writeBytes("SENTINELA".toByteArray()) }

        assertThrows(IOException::class.java) {
            copiarParaDiretorioLegado(origem, bloqueio, "audio.mp3")
        }

        assertArrayEquals("SENTINELA".toByteArray(), bloqueio.readBytes())
    }

    @Test
    fun `cancelamento remove somente a reserva desta operacao`() {
        val sentinela = "ORIGINAL".toByteArray()
        val existente = File(tempDir, "cancelado.mp3").apply { writeBytes(sentinela) }
        val origem = File(tempDir, "origem.mp3").apply { writeBytes(ByteArray(128)) }

        assertThrows(CancellationException::class.java) {
            copiarParaDiretorioLegado(origem, tempDir, "cancelado.mp3") {
                throw CancellationException("cancelado")
            }
        }

        assertTrue(existente.isFile)
        assertArrayEquals(sentinela, existente.readBytes())
        assertFalse(File(tempDir, "cancelado (1).mp3").exists())
    }
}
