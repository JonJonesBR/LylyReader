package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class LivrosGratuitosTest {

    private fun nomeDoArquivo(titulo: String) = LivroEncontrado(
        chave = "gutenberg-1",
        titulo = titulo,
        autor = "Autor",
        idioma = "pt",
        urlEpub = "https://exemplo.invalido/1.epub"
    ).nomeArquivo

    @Test
    fun `titulo com ponto inicial nao vira arquivo oculto`() {
        assertEquals("Hidden.epub", nomeDoArquivo(".Hidden"))
    }

    @Test
    fun `pontos e espacos iniciais saem do nome`() {
        assertEquals("x.epub", nomeDoArquivo("  ..x"))
    }

    @Test
    fun `caracteres proibidos viram espaco`() {
        assertEquals("a b c.epub", nomeDoArquivo("/a:b*c"))
    }

    @Test
    fun `titulo vazio ou so de pontos usa livro`() {
        assertEquals("livro.epub", nomeDoArquivo(""))
        assertEquals("livro.epub", nomeDoArquivo("..."))
    }
}
