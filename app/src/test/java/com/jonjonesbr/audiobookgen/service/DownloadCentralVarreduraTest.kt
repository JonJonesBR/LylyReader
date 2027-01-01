package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.ui.LeitorTesteApplication
import com.jonjonesbr.audiobookgen.domain.EstadoDownload
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class DownloadCentralVarreduraTest {

    private lateinit var ctx: Context
    private lateinit var listarOriginal: suspend (Context) -> Set<String>
    private lateinit var existeOriginal: suspend (Context, String) -> Boolean
    private val idsCriados = ArrayList<String>()

    @Before
    fun preparar() {
        ctx = ApplicationProvider.getApplicationContext<Application>()
        listarOriginal = DownloadCentral.listarChavesBiblioteca
        existeOriginal = DownloadCentral.livroExistePorChave
        DownloadCentral.livrosEmDownload.clear()
        idsCriados.clear()
    }

    @After
    fun limpar() {
        DownloadCentral.listarChavesBiblioteca = listarOriginal
        DownloadCentral.livroExistePorChave = existeOriginal
        DownloadCentral.livrosEmDownload.clear()
        for (id in idsCriados) {
            DownloadCentral.definirEstadoParaTeste(id, null)
        }
    }

    private fun registrarLivro(chave: String): ItemBaixavel {
        val id = "livro-$chave"
        idsCriados.add(id)
        val item = ItemBaixavel(
            id = id,
            nome = "Livro $chave",
            grupo = GrupoDownload.LIVROS,
            tamanhoMb = 1,
            isPronto = { error("isPronto não deve ser chamado para livros com chaveOrigem") },
            ocupadoBytes = { 0L },
            download = { _, _ -> },
            apagar = { },
            chaveOrigem = chave
        )
        DownloadCentral.livrosEmDownload[id] = item
        return item
    }

    @Test
    fun atualizarSemLivrosNaoListaBiblioteca() = runBlocking {
        var listagens = 0
        DownloadCentral.listarChavesBiblioteca = {
            listagens++
            emptySet()
        }

        DownloadCentral.atualizar(ctx)

        assertEquals(0, listagens)
    }

    @Test
    fun atualizarComTrintaLivrosListaUmaUnicaVezERefleteMudancas() = runBlocking {
        val totalLivros = 30
        val itens = (1..totalLivros).map { registrarLivro("ch-$it") }
        val chavesNaBiblioteca = mutableSetOf("ch-1", "ch-2", "ch-3")
        var listagens = 0
        DownloadCentral.listarChavesBiblioteca = {
            listagens++
            chavesNaBiblioteca.toSet()
        }

        DownloadCentral.atualizar(ctx)

        assertEquals(1, listagens)
        assertEquals(EstadoDownload.PRONTO, DownloadCentral.andamento.value[itens[0].id]?.estado)
        assertEquals(EstadoDownload.NAO_BAIXADO, DownloadCentral.andamento.value[itens[3].id]?.estado)

        chavesNaBiblioteca.remove("ch-1")
        chavesNaBiblioteca.add("ch-4")
        DownloadCentral.atualizar(ctx)

        assertEquals(2, listagens)
        assertEquals(EstadoDownload.NAO_BAIXADO, DownloadCentral.andamento.value[itens[0].id]?.estado)
        assertEquals(EstadoDownload.PRONTO, DownloadCentral.andamento.value[itens[3].id]?.estado)
    }

    @Test
    fun atualizarPreservaEstadosNaFilaEBaixando() = runBlocking {
        val naFila = registrarLivro("fila-1")
        val baixando = registrarLivro("baixando-1")
        DownloadCentral.definirEstadoParaTeste(naFila.id, AndamentoDownload(EstadoDownload.NA_FILA))
        DownloadCentral.definirEstadoParaTeste(baixando.id, AndamentoDownload(EstadoDownload.BAIXANDO, bytes = 12))
        DownloadCentral.listarChavesBiblioteca = { setOf("fila-1", "baixando-1") }

        DownloadCentral.atualizar(ctx)

        assertEquals(EstadoDownload.NA_FILA, DownloadCentral.andamento.value[naFila.id]?.estado)
        assertEquals(EstadoDownload.BAIXANDO, DownloadCentral.andamento.value[baixando.id]?.estado)
    }

    @Test
    fun executarNaoBaixaQuandoLivroJaExisteNaBiblioteca() = runBlocking {
        val item = registrarLivro("dup-1")
        var baixou = false
        var consultas = 0
        DownloadCentral.livroExistePorChave = { _, chave ->
            consultas++
            chave == "dup-1"
        }

        DownloadCentral.executar(ctx, item) { _, _ -> baixou = true }

        assertEquals(1, consultas)
        assertFalse(baixou)
        assertEquals(EstadoDownload.PRONTO, DownloadCentral.andamento.value[item.id]?.estado)
    }

    @Test
    fun executarGuardaACausaDoErroParaQuemEsperaODownload() = runBlocking {
        val item = registrarLivro("erro-1")
        DownloadCentral.livroExistePorChave = { _, _ -> false }
        DownloadCentral.definirEstadoParaTeste(item.id, AndamentoDownload(EstadoDownload.BAIXANDO))
        val falha = IOException("sem espaço")

        DownloadCentral.executar(ctx, item) { _, _ -> throw falha }

        val andamento = DownloadCentral.andamento.value[item.id]
        assertEquals(EstadoDownload.ERRO, andamento?.estado)
        assertEquals("sem espaço", andamento?.erro)
        assertSame(falha, andamento?.causa)
    }
}
