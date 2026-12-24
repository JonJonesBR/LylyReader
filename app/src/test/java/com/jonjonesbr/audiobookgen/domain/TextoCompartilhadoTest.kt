package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextoCompartilhadoTest {

    @Test
    fun soLinkViraLink() {
        val r = interpretarCompartilhado(null, "  https://exemplo.com/livro.epub  ")
        assertEquals(TextoCompartilhado.Link("https://exemplo.com/livro.epub"), r)
    }

    @Test
    fun textoComLinkNoMeioViraLivro() {
        val r = interpretarCompartilhado(null, "Leia em https://exemplo.com/a agora")
        assertTrue(r is TextoCompartilhado.Livro)
    }

    @Test
    fun tituloCurtoComLinkNoFimViraLink() {
        val link = "https://jornal.com/a-cheia"
        listOf("A cheia do rio\n$link", "A cheia do rio - Jornal $link ", "\"Trecho marcado\"\n\n $link").forEach {
            assertEquals(TextoCompartilhado.Link(link), interpretarCompartilhado("A cheia do rio", it))
        }
    }

    @Test
    fun textoLongoOuComVariosLinksContinuaLivro() {
        val link = "https://jornal.com/a-cheia"
        listOf("Era uma vez. ".repeat(30) + link, "$link e também $link").forEach {
            assertTrue(interpretarCompartilhado(null, it) is TextoCompartilhado.Livro)
        }
    }

    @Test
    fun vazioOuEspacosViraVazio() {
        assertEquals(TextoCompartilhado.Vazio, interpretarCompartilhado(null, null))
        assertEquals(TextoCompartilhado.Vazio, interpretarCompartilhado("assunto", ""))
        assertEquals(TextoCompartilhado.Vazio, interpretarCompartilhado(null, " \n\t  "))
    }

    @Test
    fun nomeVemDoAssunto() {
        val r = interpretarCompartilhado("Meu conto", "Era uma vez") as TextoCompartilhado.Livro
        assertEquals("Meu conto.txt", r.nomeArquivo)
        assertEquals("Era uma vez", r.texto)
    }

    @Test
    fun nomeSemAssuntoUsaPrimeirasPalavras() {
        val r = interpretarCompartilhado(null, "um dois tres quatro cinco seis sete oito") as TextoCompartilhado.Livro
        assertEquals("um dois tres quatro cinco seis.txt", r.nomeArquivo)
    }

    @Test
    fun nomeSemCaracteresProibidos() {
        val r = interpretarCompartilhado("Capítulo 1: a/b?*", "texto") as TextoCompartilhado.Livro
        assertEquals("Capítulo 1 a b.txt", r.nomeArquivo)
    }

    @Test
    fun assuntoSoComSinaisUsaAsPrimeirasPalavras() {
        val r = interpretarCompartilhado("???", "Era uma vez") as TextoCompartilhado.Livro
        assertEquals("Era uma vez.txt", r.nomeArquivo)
    }

    @Test
    fun nomeLongoTemNoMaximoSessentaCaracteres() {
        val longo = "a".repeat(100)
        val r = interpretarCompartilhado(longo, "texto") as TextoCompartilhado.Livro
        assertEquals(60 + ".txt".length, r.nomeArquivo.length)
    }
}
