package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkDeArtigoTest {

    @Test
    fun `pagina comum pode ser artigo`() {
        assertTrue(LinkDeArtigo.podeSerArtigo("https://jornal.com.br/noticia/a-cheia-do-rio"))
        assertTrue(LinkDeArtigo.podeSerArtigo("https://blog.exemplo.com/2026/cronica.html?ref=x"))
        assertTrue(LinkDeArtigo.podeSerArtigo("https://exemplo.com"))
    }

    @Test
    fun `tela de site de arquivos nao e artigo`() {
        assertFalse(LinkDeArtigo.podeSerArtigo("https://drive.google.com/uc?export=download&id=abc"))
        assertFalse(LinkDeArtigo.podeSerArtigo("https://www.dropbox.com/s/abc/pasta?dl=1"))
        assertFalse(LinkDeArtigo.podeSerArtigo("https://accounts.google.com/v3/signin"))
    }

    @Test
    fun `endereco de livro que abriu uma pagina nao e artigo`() {
        assertFalse(LinkDeArtigo.podeSerArtigo("https://exemplo.com/livros/obra.epub"))
        assertFalse(LinkDeArtigo.podeSerArtigo("https://exemplo.com/arquivo/obra.PDF?ver=1"))
    }

    @Test
    fun `charset vem do cabecalho`() {
        assertEquals("ISO-8859-1", LinkDeArtigo.charsetDe("text/html; charset=ISO-8859-1"))
        assertEquals("utf-8", LinkDeArtigo.charsetDe("text/html;Charset=\"utf-8\""))
        assertNull(LinkDeArtigo.charsetDe("text/html"))
        assertNull(LinkDeArtigo.charsetDe(null))
    }

    @Test
    fun `recusa do site e diferente de falha de conexao`() {
        listOf(401, 403, 451).forEach { assertEquals(MotivoLink.RECUSADO, LinkDeArtigo.motivoDaResposta(it)) }
        listOf(404, 500, 503).forEach { assertEquals(MotivoLink.REDE, LinkDeArtigo.motivoDaResposta(it)) }
    }

    @Test
    fun `nome do arquivo vem do titulo ou do site`() {
        val url = "https://www.jornal.com.br/noticia"
        assertEquals("A cheia o que mudou.html", LinkDeArtigo.nomeDoArquivo("A cheia: o que mudou?", url))
        assertEquals("jornal.com.br.html", LinkDeArtigo.nomeDoArquivo("", url))
        assertEquals("artigo.html", LinkDeArtigo.nomeDoArquivo("  ", "nada"))
        assertEquals(60 + ".html".length, LinkDeArtigo.nomeDoArquivo("a".repeat(100), url).length)
    }
}
