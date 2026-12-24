package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.LinkException
import com.jonjonesbr.audiobookgen.domain.MotivoLink
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Do link à biblioteca, sem rede nem Python: o arquivo entra como está e a página vira só o texto do artigo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImportacaoDeLinkTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val contexto: Context = ApplicationProvider.getApplicationContext()
    private val baixarPadrao = ImportacaoDeLink.baixar
    private val extrairPadrao = ImportacaoDeLink.extrairArtigo
    private val url = "https://www.jornal.com/a-cheia"
    private lateinit var baixado: File

    @Before
    fun limpar() {
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    @After
    fun apagar() {
        ImportacaoDeLink.baixar = baixarPadrao
        ImportacaoDeLink.extrairArtigo = extrairPadrao
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    private fun servir(nome: String, conteudo: String, pagina: LinkDownloader.Pagina? = null) {
        baixado = pasta.newFile("baixado.tmp").apply { writeText(conteudo) }
        ImportacaoDeLink.baixar = { _, _ -> LinkDownloader.Baixado(baixado, nome, pagina) }
    }

    private fun sobrasNoCache() = contexto.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("artigo_") }

    @Test
    fun `arquivo de livro entra como veio`() = runBlocking {
        servir("Meu Livro.txt", "Era uma vez um livro de teste.")
        ImportacaoDeLink.extrairArtigo = { _, _, _, _ -> error("não é página") }

        val livro = ImportacaoDeLink.importar(contexto, url)

        assertEquals("txt", livro.formato)
        assertEquals("Meu Livro", livro.titulo)
        assertFalse(baixado.exists())
    }

    @Test
    fun `download antigo que sobrou no cache sai e o recente fica`() = runBlocking {
        val antigo = File(contexto.cacheDir, "link_antigo.tmp").apply { writeText("x") }
        val recente = File(contexto.cacheDir, "link_recente.tmp").apply { writeText("x") }
        assertTrue(antigo.setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1000L))
        servir("Meu Livro.txt", "Era uma vez um livro de teste.")

        ImportacaoDeLink.importar(contexto, url)

        assertFalse(antigo.exists())
        assertTrue(recente.delete())
    }

    @Test
    fun `pagina entra so com o texto do artigo e o titulo inteiro`() = runBlocking {
        val titulo = "A cheia do rio: o que mudou na cidade, bairro por bairro, desde a primeira semana de março"
        servir("pagina.html", "<nav>menu</nav>", LinkDownloader.Pagina(url, "ISO-8859-1"))
        var charsetRecebido: String? = null
        ImportacaoDeLink.extrairArtigo = { _, pagina, destino, charset ->
            assertEquals(baixado, pagina)
            charsetRecebido = charset
            destino.writeText("<h1>$titulo</h1><p>Só o artigo.</p>")
            titulo
        }

        val livro = ImportacaoDeLink.importar(contexto, url)

        assertEquals("html", livro.formato)
        assertEquals(titulo, livro.titulo)
        assertEquals("ISO-8859-1", charsetRecebido)
        assertTrue(BibliotecaStore.arquivoDo(contexto, livro).readText().endsWith("<p>Só o artigo.</p>"))
        assertFalse(baixado.exists())
        assertEquals(emptyList<File>(), sobrasNoCache())
    }

    @Test
    fun `artigo sem titulo fica com o nome do site`() = runBlocking {
        servir("pagina.html", "x", LinkDownloader.Pagina(url, null))
        ImportacaoDeLink.extrairArtigo = { _, _, destino, _ -> destino.writeText("<p>Texto.</p>").let { "" } }

        assertEquals("jornal.com", ImportacaoDeLink.importar(contexto, url).titulo)
    }

    @Test
    fun `pagina sem texto para ler avisa e nao deixa nada para tras`() {
        servir("pagina.html", "<form>login</form>", LinkDownloader.Pagina(url, null))
        ImportacaoDeLink.extrairArtigo = { _, _, _, _ -> null }

        val erro = assertThrows(LinkException::class.java) {
            runBlocking { ImportacaoDeLink.importar(contexto, url) }
        }

        assertEquals(MotivoLink.SEM_ARTIGO, erro.motivo)
        assertEquals(0, runBlocking { BibliotecaStore.listar(contexto) }.size)
        assertFalse(baixado.exists())
        assertEquals(emptyList<File>(), sobrasNoCache())
    }
}
