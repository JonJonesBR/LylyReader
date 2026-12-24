package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdiomaDoLivroTest {
    private val cabecalhoEmIngles =
        "The Project Gutenberg eBook of this book. The terms of use are in the text. ".repeat(30)
    private val corpoEmEspanhol =
        "El hombre de la casa era muy pobre, pero su mujer tenía los hijos en la ciudad. ".repeat(150)
    private val licencaEmIngles =
        "This eBook is for the use of anyone anywhere at no cost and with almost no restrictions. ".repeat(30)

    @Test fun detectaEspanholMesmoComCabecalhoEmIngles() {
        assertEquals("es-ES", LanguageDetector.idiomaDoLivro(cabecalhoEmIngles + corpoEmEspanhol + licencaEmIngles))
    }

    @Test fun trechosReaisDeLivros() {
        val quixote = "En un lugar de la Mancha, de cuyo nombre no quiero acordarme, no ha mucho tiempo que " +
            "vivía un hidalgo de los de lanza en astillero, adarga antigua, rocín flaco y galgo corredor."
        val casmurro = "Uma noite destas, vindo da cidade para o Engenho Novo, encontrei no trem da Central um " +
            "rapaz aqui do bairro, que eu conheço de vista e de chapéu."
        assertEquals("es-ES", LanguageDetector.idiomaDoLivro(quixote))
        assertEquals("pt-BR", LanguageDetector.idiomaDoLivro(casmurro))
    }

    @Test fun empateNoMioloNaoDaIdioma() {
        assertNull(LanguageDetector.idiomaDoLivro("the el the el"))
    }

    @Test fun textoSemPalavrasConhecidasNaoDaIdioma() {
        assertNull(LanguageDetector.idiomaDoLivro("xyz qwe 123 ..."))
    }
}
