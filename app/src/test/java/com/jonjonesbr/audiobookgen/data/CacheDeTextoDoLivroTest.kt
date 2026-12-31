package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CacheDeTextoDoLivroTest {
    @get:Rule val pasta = TemporaryFolder()

    private val ctx = RuntimeEnvironment.getApplication()
    private val pastaDoCache: File get() = File(ctx.cacheDir, "texto_livros")

    @Before
    fun zeraOCache() {
        CacheDeTextoDoLivro.limpar(ctx)
    }

    @Test
    fun tamanhoContaJsonETemporarios() {
        pastaDoCache.mkdirs()
        File(pastaDoCache, "a.json").writeText("0123456789")
        File(pastaDoCache, "b.json.123.tmp").writeText("01234")
        assertEquals(15L, CacheDeTextoDoLivro.tamanhoBytes(ctx))
    }

    @Test
    fun limparZeraOCache() {
        pastaDoCache.mkdirs()
        File(pastaDoCache, "a.json").writeText("0123456789")
        File(pastaDoCache, "b.json.123.tmp").writeText("01234")
        CacheDeTextoDoLivro.limpar(ctx)
        assertEquals(0L, CacheDeTextoDoLivro.tamanhoBytes(ctx))
        assertFalse(File(pastaDoCache, "a.json").exists())
        // Pasta ausente também não lança
        CacheDeTextoDoLivro.limpar(ctx)
        assertEquals(0L, CacheDeTextoDoLivro.tamanhoBytes(ctx))
    }

    @Test
    fun temporarioVelhoSomeAoGravarEOnovoFica() {
        pastaDoCache.mkdirs()
        val umaHoraEMeiaAtras = System.currentTimeMillis() - 90L * 60L * 1000L
        val velho = File(pastaDoCache, "antigo.json.1.tmp").apply { writeText("resto") }
        velho.setLastModified(umaHoraEMeiaAtras)
        val recente = File(pastaDoCache, "em_andamento.json.2.tmp").apply { writeText("gravando") }

        val livro = pasta.newFile("livro.txt").apply { writeText("teste") }
        val chave = CacheDeTextoDoLivro.chaveBruto(livro.path)
        assertNotNull(chave)
        val texto = TextoExtraido(emptyList(), listOf(Paragrafo("Olá.", 0, 0)), 4)
        CacheDeTextoDoLivro.gravar(ctx, chave, texto)

        assertFalse(velho.exists())
        assertTrue(recente.exists())
        assertEquals(texto, CacheDeTextoDoLivro.ler(ctx, chave))
    }
}
