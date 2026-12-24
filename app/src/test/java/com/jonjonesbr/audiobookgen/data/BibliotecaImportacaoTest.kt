package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private val substituicaoPadrao = BibliotecaStore.substituirArquivo
    private val leituraPadrao = MetadadosDeArquivo.lerPython

    @Before
    fun limpar() {
        BibliotecaStore.substituirArquivo = substituicaoPadrao
        MetadadosDeArquivo.lerPython = leituraPadrao
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    @After
    fun apagar() {
        BibliotecaStore.substituirArquivo = substituicaoPadrao
        MetadadosDeArquivo.lerPython = leituraPadrao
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

    @Test
    fun `falha na troca atomica preserva livro json anterior e limpa temporario`() = runBlocking {
        val bytes = "Conteúdo para testar falha de gravação".toByteArray()
        val livro = BibliotecaStore.importarDeUri(contexto, arquivo("original.txt", bytes), "original.txt")
        val pastaLivro = File(BibliotecaStore.dir(contexto), livro.id)
        val jsonArquivo = File(pastaLivro, "livro.json")
        val bytesAntes = jsonArquivo.readBytes()

        BibliotecaStore.substituirArquivo = { _, _ -> throw IOException("troca recusada") }

        assertThrows(IOException::class.java) {
            runBlocking { BibliotecaStore.organizar(contexto, livro.id) { it.copy(favorito = true) } }
        }

        assertArrayEquals(bytesAntes, jsonArquivo.readBytes())
        val recarregado = BibliotecaStore.porId(contexto, livro.id)
        assertNotNull(recarregado)
        assertFalse(recarregado!!.favorito)
        val restosTmp = pastaLivro.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("sobrou arquivo temporário: $restosTmp", restosTmp.isEmpty())
    }

    @Test
    fun `reimportar com livro json ilegivel preserva pasta e nao expoe caminho`() = runBlocking {
        val bytes = "Mesmo livro com metadados corrompidos".toByteArray()
        val livro = BibliotecaStore.importarDeUri(contexto, arquivo("livro.txt", bytes), "livro.txt")
        val pastaLivro = File(BibliotecaStore.dir(contexto), livro.id)
        val jsonArquivo = File(pastaLivro, "livro.json")
        val arquivoLivro = BibliotecaStore.arquivoDo(contexto, livro)
        jsonArquivo.writeText("{json-corrompido")

        val erro = assertThrows(IOException::class.java) {
            runBlocking { BibliotecaStore.importarDeUri(contexto, arquivo("livro2.txt", bytes), "livro2.txt") }
        }

        assertFalse("erro não deve vazar caminho", erro.message.orEmpty().contains(pastaLivro.absolutePath))
        assertTrue(arquivoLivro.isFile)
        assertArrayEquals(bytes, arquivoLivro.readBytes())
        assertEquals("{json-corrompido", jsonArquivo.readText())
    }

    @Test
    fun `organizar e marcarAberto simultaneos preservam ambos os campos sem deixar temporario`() = runBlocking {
        val bytes = "Livro para atualização simultânea".toByteArray()
        val livro = BibliotecaStore.importarDeUri(contexto, arquivo("concorrente.txt", bytes), "concorrente.txt")
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        val pastaLivro = File(BibliotecaStore.dir(contexto), livro.id)

        val t1 = async {
            BibliotecaStore.organizar(contexto, livro.id) {
                it.copy(favorito = true, colecao = "Clássicos")
            }
        }
        val t2 = async { BibliotecaStore.marcarAberto(contexto, caminho) }
        t1.await()
        t2.await()

        val final = BibliotecaStore.porId(contexto, livro.id)
        assertNotNull(final)
        assertTrue(final!!.favorito)
        assertEquals("Clássicos", final.colecao)
        assertNotNull(final.abertoEm)
        val restosTmp = pastaLivro.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("sobrou arquivo temporário: $restosTmp", restosTmp.isEmpty())
    }

    /** Faz de conta que o Python devolveu estes metadados para o arquivo (na JVM não há Python). */
    private fun metadadosDoPython(titulo: String?, autor: String? = null) {
        MetadadosDeArquivo.lerPython = { _, _, _ ->
            JSONObject()
                .put("titulo", titulo ?: JSONObject.NULL)
                .put("autor", autor ?: JSONObject.NULL)
                .put("capa", JSONObject.NULL)
                .toString()
        }
    }

    @Test
    fun `pdf com titulo e autor no proprio arquivo usa esses dados`() = runBlocking {
        metadadosDoPython("Relatório Anual", "Ana Lima")

        val livro = BibliotecaStore.importarDeUri(
            contexto, arquivo("baixado.pdf", "%PDF-1.4 falso".toByteArray()), "baixado.pdf"
        )

        assertEquals("Relatório Anual", livro.titulo)
        assertEquals("Ana Lima", livro.autor)
    }

    @Test
    fun `titulo padrao de ferramenta no arquivo cai no nome do arquivo`() = runBlocking {
        metadadosDoPython("Untitled")

        val livro = BibliotecaStore.importarDeUri(
            contexto, arquivo("Meu Relatorio.docx", "conteudo".toByteArray()), "Meu Relatorio.docx"
        )

        assertEquals("Meu Relatorio", livro.titulo)
    }

    @Test
    fun `pdf sem metadados entra com o nome do arquivo`() = runBlocking {
        metadadosDoPython(null)

        val livro = BibliotecaStore.importarDeUri(
            contexto, arquivo("Sem Metadados.pdf", "%PDF-1.4 falso".toByteArray()), "Sem Metadados.pdf"
        )

        assertEquals("Sem Metadados", livro.titulo)
        assertNull(livro.autor)
    }

    @Test
    fun `pdf protegido ou ruim entra sem capa`() = runBlocking {
        metadadosDoPython(null)

        val livro = BibliotecaStore.importarDeUri(
            contexto, arquivo("protegido.pdf", "%PDF-1.7 criptografado".toByteArray()), "protegido.pdf"
        )

        assertFalse(livro.temCapa)
        assertNull(BibliotecaStore.capaDo(contexto, livro))
        assertTrue(BibliotecaStore.arquivoDo(contexto, livro).isFile)
    }

    @Test
    fun `falha no python nao impede a importacao do pdf`() = runBlocking {
        MetadadosDeArquivo.lerPython = { _, _, _ -> throw IllegalStateException("python indisponível") }

        val livro = BibliotecaStore.importarDeUri(
            contexto, arquivo("quebrado.pdf", "%PDF-1.4 falso".toByteArray()), "quebrado.pdf"
        )

        assertEquals("quebrado", livro.titulo)
        assertEquals(1, BibliotecaStore.listar(contexto).size)
    }

    @Test
    fun `titulo escolhido no catalogo vence o titulo do pdf`() = runBlocking {
        metadadosDoPython("Título do arquivo", "usuario-do-pc")
        val pdf = pasta.newFile("catalogo.pdf").apply { writeBytes("%PDF-1.4 falso".toByteArray()) }

        val livro = BibliotecaStore.importarArquivo(
            contexto, pdf, "catalogo.pdf", OrigemLivro.ARQUIVO, null, "Título do catálogo", "Autora do catálogo"
        )

        assertEquals("Título do catálogo", livro.titulo)
        assertEquals("Autora do catálogo", livro.autor)
    }

    @Test
    fun `livro que ja esta na biblioteca nao e lido de novo`() = runBlocking {
        metadadosDoPython("Relatório Anual")
        val origem = arquivo("baixado.pdf", "%PDF-1.4 falso".toByteArray())
        BibliotecaStore.importarDeUri(contexto, origem, "baixado.pdf")
        var leituras = 0
        MetadadosDeArquivo.lerPython = { _, _, _ -> leituras++; null }

        val repetido = BibliotecaStore.importarDeUri(contexto, origem, "baixado.pdf")

        assertEquals("Relatório Anual", repetido.titulo)
        assertEquals(0, leituras)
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
