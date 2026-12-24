package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FormatoDeLivroTest {
    private fun lerFonte(relativo: String): String =
        listOf(File(relativo), File("app/$relativo")).first { it.isFile }.readText(Charsets.UTF_8)

    private val extensoes = FormatoDeLivro.values().flatMap { it.extensoes }.toSet()
    private val mimes = FormatoDeLivro.values().flatMap { it.mimes }.toSet()

    @Test
    fun todosOsFormatosDoManifestoExistemNaLista() {
        val doManifesto = Regex("android:mimeType=\"([^\"]+)\"")
            .findAll(lerFonte("src/main/AndroidManifest.xml"))
            .map { it.groupValues[1] }
            .toSet() - "application/octet-stream"

        assertEquals(emptySet<String>(), doManifesto - mimes)
        // E o contrário: todo formato da lista é oferecido pelo "Abrir com".
        assertTrue(FormatoDeLivro.values().all { formato -> formato.mimes.any { it in doManifesto } })
    }

    @Test
    fun listaKotlinIgualADoPython() {
        val fonte = lerFonte("src/main/python/core_processor_android.py")
        val bloco = Regex("FORMATOS_SUPORTADOS = \\{([^}]*)\\}").find(fonte)!!.groupValues[1]
        val doPython = Regex("\"\\.([a-z0-9]+)\"").findAll(bloco).map { it.groupValues[1] }.toSet()

        assertEquals(extensoes, doPython)
    }

    @Test
    fun formatoSaiDaExtensaoEDepoisDoMime() {
        assertEquals(FormatoDeLivro.FB2, formatoDe("Livro.FB2", null))
        assertEquals(FormatoDeLivro.AZW3, formatoDe("livro.azw3", "application/octet-stream"))
        assertEquals(FormatoDeLivro.HTML, formatoDe("pagina", "text/html; charset=utf-8"))
        assertEquals(FormatoDeLivro.EPUB, formatoDe("livro.epub", "text/html"))
        assertNull(formatoDe("livro.fb2.zip", null))
        assertNull(formatoDe("foto.png", "image/png"))
        assertNull(formatoDe("semextensao", null))
    }

    @Test
    fun arquivoSemExtensaoGanhaADoTipo() {
        assertEquals("pagina.html", ImportedFileNamePolicy.safeCacheName("pagina", "f", "text/html"))
        assertEquals("obra.fb2", ImportedFileNamePolicy.safeCacheName("obra", "f", "application/x-fictionbook+xml"))
    }

    @Test
    fun linkNaoAceitaPaginaHtmlMasAceitaOsOutrosFormatosNovos() {
        assertNull(LinkDeLivro.nomeComExtensao("pagina.html", null))
        assertNull(LinkDeLivro.nomeComExtensao("pagina", "text/html"))
        assertEquals("a.fb2", LinkDeLivro.nomeComExtensao("a.fb2", null))
        assertEquals("a.azw3", LinkDeLivro.nomeComExtensao("a", "application/x-mobi8-ebook"))
    }
}
