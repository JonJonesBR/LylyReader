package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TituloDoArquivoTest {

    @Test
    fun `titulo vazio ou so com espacos e recusado`() {
        assertNull(tituloUtil(null))
        assertNull(tituloUtil(""))
        assertNull(tituloUtil("   "))
    }

    @Test
    fun `titulos padrao de ferramenta sao recusados`() {
        assertNull(tituloUtil("Untitled"))
        assertNull(tituloUtil("untitled"))
        assertNull(tituloUtil("Sem título"))
        assertNull(tituloUtil("sem titulo"))
        assertNull(tituloUtil("Microsoft Word - relatorio.docx"))
    }

    @Test
    fun `nome de arquivo no titulo e recusado`() {
        assertNull(tituloUtil("relatorio-final.pdf"))
        assertNull(tituloUtil("Capitulos.DOCX"))
    }

    @Test
    fun `so digitos nao servem de titulo`() {
        assertNull(tituloUtil("2024"))
    }

    @Test
    fun `titulo real e devolvido sem espacos nas bordas`() {
        assertEquals("Dom Casmurro", tituloUtil("  Dom Casmurro "))
        assertEquals("Mr.Bean", tituloUtil("Mr.Bean"))
    }

    @Test
    fun `titulo escolhido pela pessoa vence o do arquivo`() {
        assertEquals(
            "Título do catálogo",
            escolherTituloDoArquivo("Título do arquivo", "Título do catálogo", "nome")
        )
    }

    @Test
    fun `titulo do arquivo vale quando nao ha titulo escolhido`() {
        assertEquals("Título do arquivo", escolherTituloDoArquivo("Título do arquivo", " ", "nome"))
    }

    @Test
    fun `sem titulo util o nome do arquivo e usado`() {
        assertEquals("relatorio", escolherTituloDoArquivo("Untitled", null, "relatorio"))
    }
}
