package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.util.UUID

/**
 * Testes da exclusão verificável de livros (separação entre remoção lógica e limpeza física,
 * falhas parciais, dupla confirmação e recuperação após interrupção).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BibliotecaExclusaoTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val contexto: Context = ApplicationProvider.getApplicationContext()
    private val moverPadrao = BibliotecaStore.moverPasta
    private val excluirPadrao = BibliotecaStore.excluirPasta

    @Before
    fun limpar() {
        restaurarGanchos()
        BibliotecaStore.dir(contexto).deleteRecursively()
        contexto.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun finalizar() {
        restaurarGanchos()
        BibliotecaStore.dir(contexto).deleteRecursively()
        contexto.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun restaurarGanchos() {
        BibliotecaStore.moverPasta = moverPadrao
        BibliotecaStore.excluirPasta = excluirPadrao
    }

    private suspend fun importarTexto(nome: String, texto: String): LivroBiblioteca {
        val arquivo = pasta.newFile(nome).apply { writeText(texto) }
        return BibliotecaStore.importarDeUri(contexto, Uri.fromFile(arquivo), nome)
    }

    private fun prefs() = contexto.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE)

    @Test
    fun `mover recusado preserva livro pasta e marcadores`() = runBlocking {
        val livro = importarTexto("falha_mover.txt", "Conteúdo que não pode ser perdido.")
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        BookmarkStore.adicionar(contexto, caminho, "Cap. 1", 3)
        prefs().edit().putInt("reader_scroll_$caminho", 12).apply()

        BibliotecaStore.moverPasta = { _, _ -> throw IOException("move recusado") }

        val resultado = BibliotecaStore.apagar(contexto, livro)

        assertEquals(ResultadoExclusao.FalhaAntesDeMover, resultado)
        assertNotNull(BibliotecaStore.porId(contexto, livro.id))
        assertTrue(File(caminho).isFile)
        assertEquals(listOf(3), BookmarkStore.listarPara(contexto, caminho).map { it.indiceParagrafo })
        assertEquals(12, prefs().getInt("reader_scroll_$caminho", -1))
    }

    @Test
    fun `limpeza fisica recusada retorna pendencia e remove apenas do indice`() = runBlocking {
        val livro = importarTexto("falha_limpeza.txt", "Conteúdo de teste.")
        val outro = importarTexto("preservado.txt", "Outro livro intacto.")
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        BookmarkStore.adicionar(contexto, caminho, "Cap. 1", 5)

        BibliotecaStore.excluirPasta = { false }

        val resultado = BibliotecaStore.apagar(contexto, livro)

        assertEquals(ResultadoExclusao.LimpezaPendente, resultado)
        assertTrue(BookmarkStore.listarPara(contexto, caminho).isEmpty())
        assertTrue(BibliotecaStore.listarSincrono(contexto).map { it.id } == listOf(outro.id))
        assertTrue(File(BibliotecaStore.arquivoDo(contexto, outro).absolutePath).isFile)
        val pendentes = BibliotecaStore.dir(contexto)
            .listFiles { f -> f.isDirectory && f.name.startsWith(".removendo-${livro.id}-") }
            .orEmpty()
        assertEquals(1, pendentes.size)
    }

    @Test
    fun `recuperacao conclui limpeza pendente deixada apos interrupcao`() = runBlocking {
        val livro = importarTexto("interrompido.txt", "Texto interrompido.")
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        BookmarkStore.adicionar(contexto, caminho, "Cap. 2", 8)

        val pastaOriginal = File(BibliotecaStore.dir(contexto), livro.id)
        val pastaPendente = File(BibliotecaStore.dir(contexto), ".removendo-${livro.id}-${UUID.randomUUID()}")
        assertTrue(pastaOriginal.renameTo(pastaPendente))

        assertTrue(BibliotecaStore.recuperarRemocoesPendentes(contexto))
        assertFalse(pastaPendente.exists())
        assertTrue(BookmarkStore.listarPara(contexto, caminho).isEmpty())
    }

    @Test
    fun `dupla confirmacao concorrente remove uma vez e devolve ausente na outra`() = runBlocking {
        val livro = importarTexto("duplo.txt", "Dupla confirmação.")

        val r1 = async { BibliotecaStore.apagar(contexto, livro) }
        val r2 = async { BibliotecaStore.apagar(contexto, livro) }
        val resultados = setOf(r1.await(), r2.await())

        assertEquals(setOf(ResultadoExclusao.Removido, ResultadoExclusao.Ausente), resultados)
        assertTrue(BibliotecaStore.listar(contexto).isEmpty())
    }

    @Test
    fun `reimportacao com nova pasta valida nao apaga dados novos pela pasta antiga`() = runBlocking {
        val conteudo = "Reimportação após pendência."
        val livro = importarTexto("reimportar.txt", conteudo)
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        val pastaOriginal = File(BibliotecaStore.dir(contexto), livro.id)
        val pastaPendente = File(BibliotecaStore.dir(contexto), ".removendo-${livro.id}-${UUID.randomUUID()}")
        assertTrue(pastaOriginal.renameTo(pastaPendente))

        // Simula nova pasta válida já existente com novos marcadores.
        val nova = pasta.newFile("copia.txt").apply { writeText(conteudo) }
        val pastaRecriada = File(BibliotecaStore.dir(contexto), livro.id).apply { mkdirs() }
        nova.copyTo(File(pastaRecriada, livro.nomeArquivo), overwrite = true)
        File(pastaPendente, "livro.json").copyTo(File(pastaRecriada, "livro.json"), overwrite = true)
        BookmarkStore.adicionar(contexto, caminho, "Novo marcador", 9)

        assertTrue(BibliotecaStore.recuperarRemocoesPendentes(contexto))
        assertFalse(pastaPendente.exists())
        assertEquals(listOf(9), BookmarkStore.listarPara(contexto, caminho).map { it.indiceParagrafo })
    }

    @Test
    fun `pasta pendente ambigua e preservada e bloqueia reimportacao do mesmo id`() = runBlocking {
        val conteudo = "Livro com pendência ambígua."
        val livro = importarTexto("ambiguo.txt", conteudo)
        val pastaOriginal = File(BibliotecaStore.dir(contexto), livro.id)
        val pastaPendente = File(BibliotecaStore.dir(contexto), ".removendo-${livro.id}-${UUID.randomUUID()}")
        assertTrue(pastaOriginal.renameTo(pastaPendente))
        File(pastaPendente, "livro.json").writeText("{json invalido")

        assertFalse(BibliotecaStore.recuperarRemocoesPendentes(contexto))
        assertTrue(pastaPendente.exists())

        val novoArquivo = pasta.newFile("ambiguo_novo.txt").apply { writeText(conteudo) }
        assertThrows(IOException::class.java) {
            runBlocking { BibliotecaStore.importarDeUri(contexto, Uri.fromFile(novoArquivo), "ambiguo_novo.txt") }
        }
        assertTrue(pastaPendente.exists())
    }

    @Test
    fun `id invalido falha antes de mover sem tocar fora da biblioteca`() = runBlocking {
        val fora = File(contexto.filesDir, "fora_biblioteca").apply { mkdirs() }
        val marcador = File(fora, "intacto.txt").apply { writeText("ok") }
        val livroInvalido = LivroBiblioteca(
            id = "../fora_biblioteca",
            titulo = "Inválido",
            autor = null,
            origem = OrigemLivro.ARQUIVO,
            chaveOrigem = null,
            formato = "txt",
            nomeArquivo = "intacto.txt",
            tamanhoBytes = 2L,
            adicionadoEm = 1L,
            abertoEm = null,
            temCapa = false
        )

        val resultado = BibliotecaStore.apagar(contexto, livroInvalido)

        assertEquals(ResultadoExclusao.FalhaAntesDeMover, resultado)
        assertTrue(marcador.isFile)
    }
}
