package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversaoComPersonagensRegrasTest {

    @Test
    fun semVozesAtribuidasNaoUsaOMapa() {
        assertFalse(ConversaoComPersonagensRegras.usarMapa(false, true, true, "epub"))
    }

    @Test
    fun semTextoDoMapaNaoUsaOMapa() {
        assertFalse(ConversaoComPersonagensRegras.usarMapa(true, false, true, "pdf"))
    }

    @Test
    fun epubSemCapitulosNoMapaNaoUsaOMapa() {
        assertFalse(ConversaoComPersonagensRegras.usarMapa(true, true, false, "epub"))
    }

    @Test
    fun epubEmMaiusculoSemCapitulosNoMapaNaoUsaOMapa() {
        assertFalse(ConversaoComPersonagensRegras.usarMapa(true, true, false, "EPUB"))
    }

    @Test
    fun txtEMdComCapitulosNoMapaUsamOMapa() {
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "txt"))
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "md"))
    }

    @Test
    fun todosOsFormatosComCapitulosSaoReconhecidos() {
        listOf("EPUB", "txt", "md", "pdf", "docx", "doc", "mobi", "fb2", "html", "htm", "azw3").forEach { ext ->
            assertTrue(
                "Esperava capítulos na extração para $ext",
                ConversaoComPersonagensRegras.formatoTemCapitulosNaExtracao(ext)
            )
        }
        assertFalse(ConversaoComPersonagensRegras.formatoTemCapitulosNaExtracao("rtf"))
    }

    @Test
    fun pdfEDocxUsamOMapaQuandoEleTrazCapitulos() {
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "pdf"))
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "docx"))
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "fb2"))
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, true, "azw3"))
        assertFalse(ConversaoComPersonagensRegras.usarMapa(true, true, false, "pdf"))
        assertTrue(ConversaoComPersonagensRegras.usarMapa(true, true, false, "rtf"))
    }
}
