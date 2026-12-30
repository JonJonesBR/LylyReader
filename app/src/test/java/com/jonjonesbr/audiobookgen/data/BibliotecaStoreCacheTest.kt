package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BibliotecaStoreCacheTest {

    private val contexto: Context = ApplicationProvider.getApplicationContext()
    private val leitorPadrao = BibliotecaStore.lerTextoJson

    @Before
    fun preparar() {
        BibliotecaStore.dir(contexto).deleteRecursively()
        BibliotecaStore.limparCacheEmMemoria()
        BibliotecaStore.lerTextoJson = leitorPadrao
    }

    @After
    fun restaurar() {
        BibliotecaStore.lerTextoJson = leitorPadrao
        BibliotecaStore.limparCacheEmMemoria()
        BibliotecaStore.dir(contexto).deleteRecursively()
    }

    @Test
    fun `listarSincrono reaproveita cache de livro json sem reler disco e invalida ao alterar`() {
        val pastaLivro = File(BibliotecaStore.dir(contexto), "livro1").apply { mkdirs() }
        File(pastaLivro, "obra.txt").writeText("conteudo")
        val json = File(pastaLivro, "livro.json")
        val original = criarLivro(id = "livro1", titulo = "Dom Casmurro")
        json.writeText(original.toJson())

        var leituras = 0
        BibliotecaStore.lerTextoJson = { arquivo ->
            leituras++
            arquivo.readText()
        }

        val primeira = BibliotecaStore.listarSincrono(contexto)
        val segunda = BibliotecaStore.listarSincrono(contexto)

        assertEquals(1, primeira.size)
        assertEquals("Dom Casmurro", primeira.first().titulo)
        assertEquals(1, segunda.size)
        assertEquals("Dom Casmurro", segunda.first().titulo)
        assertEquals(1, leituras)

        // Alterar o arquivo (tamanho diferente) invalida a entrada do cache.
        val atualizado = original.copy(titulo = "Memorias Postumas de Bras Cubas")
        json.writeText(atualizado.toJson())

        val terceira = BibliotecaStore.listarSincrono(contexto)
        assertEquals("Memorias Postumas de Bras Cubas", terceira.first().titulo)
        assertEquals(2, leituras)
    }

    private fun criarLivro(id: String, titulo: String) = LivroBiblioteca(
        id = id,
        titulo = titulo,
        autor = "Machado de Assis",
        origem = OrigemLivro.ARQUIVO,
        chaveOrigem = null,
        formato = "txt",
        nomeArquivo = "obra.txt",
        tamanhoBytes = 8L,
        adicionadoEm = 1_000L,
        abertoEm = null,
        temCapa = false
    )
}
