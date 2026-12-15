package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Importar um livro do aparelho para a biblioteca, pelo mesmo caminho do seletor de arquivos (uma Uri).
 * Cobre no CI o passo "importar um livro" do teste manual.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BibliotecaImportacaoTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val contexto: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun limpar() {
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    @After
    fun apagar() {
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    private fun arquivo(nome: String, bytes: ByteArray): Uri =
        Uri.fromFile(pasta.newFile(nome).apply { writeBytes(bytes) })

    @Test
    fun `livro em texto entra na biblioteca com o nome do arquivo`() = runBlocking {
        val conteudo = "Capítulo 1\n\nEra uma vez um livro de teste.".toByteArray()

        val livro = BibliotecaStore.importarDeUri(contexto, arquivo("Meu Livro.txt", conteudo), "Meu Livro.txt")

        assertEquals("txt", livro.formato)
        assertEquals("Meu Livro", livro.titulo)
        assertArrayEquals(conteudo, BibliotecaStore.arquivoDo(contexto, livro).readBytes())
        assertEquals(listOf(livro.id), BibliotecaStore.listar(contexto).map { it.id })
    }

    @Test
    fun `epub entra com titulo e autor do proprio livro`() = runBlocking {
        val livro = BibliotecaStore.importarDeUri(contexto, arquivo("baixado.epub", epub()), "baixado.epub")

        assertEquals("epub", livro.formato)
        assertEquals("Dom Casmurro", livro.titulo)
        assertEquals("Machado de Assis", livro.autor)
        assertEquals(1, BibliotecaStore.listar(contexto).size)
    }

    @Test
    fun `o mesmo livro importado duas vezes aparece uma vez so`() = runBlocking {
        val bytes = "Mesmo conteúdo".toByteArray()
        val primeiro = BibliotecaStore.importarDeUri(contexto, arquivo("a.txt", bytes), "a.txt")
        val segundo = BibliotecaStore.importarDeUri(contexto, arquivo("b.txt", bytes), "b.txt")

        assertEquals(primeiro.id, segundo.id)
        assertEquals(1, BibliotecaStore.listar(contexto).size)
    }

    @Test
    fun `arquivo vazio e recusado e nao deixa nada na biblioteca`() {
        val vazio = arquivo("vazio.txt", ByteArray(0))

        assertThrows(IOException::class.java) {
            runBlocking { BibliotecaStore.importarDeUri(contexto, vazio, "vazio.txt") }
        }

        assertTrue(runBlocking { BibliotecaStore.listar(contexto) }.isEmpty())
        val restos = BibliotecaStore.dir(contexto).listFiles().orEmpty().filter { it.name.endsWith(".part") }
        assertTrue("sobrou arquivo temporário: $restos", restos.isEmpty())
    }

    /** EPUB mínimo: container.xml apontando para um OPF com título e autor. */
    private fun epub(): ByteArray {
        val destino = File(pasta.root, "montado.epub")
        ZipOutputStream(destino.outputStream()).use { zip ->
            fun entrada(nome: String, texto: String) {
                zip.putNextEntry(ZipEntry(nome))
                zip.write(texto.toByteArray())
                zip.closeEntry()
            }
            entrada("mimetype", "application/epub+zip")
            entrada(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" """ +
                    """xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>""" +
                    """<rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>""" +
                    """</rootfiles></container>"""
            )
            entrada(
                "OEBPS/content.opf",
                """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0">""" +
                    """<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""" +
                    """<dc:title>Dom Casmurro</dc:title><dc:creator>Machado de Assis</dc:creator>""" +
                    """</metadata><manifest/><spine/></package>"""
            )
        }
        return destino.readBytes()
    }
}
