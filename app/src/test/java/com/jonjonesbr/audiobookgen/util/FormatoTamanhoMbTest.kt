package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatoTamanhoMbTest {

    private val ptBr = Locale("pt", "BR")

    @Test
    fun `usa virgula como separador em pt-BR`() {
        assertEquals("12,5", tamanhoMbParaExibir("12.5", ptBr))
    }

    @Test
    fun `mantem ponto como separador em ingles`() {
        assertEquals("12.5", tamanhoMbParaExibir("12.5", Locale.US))
    }

    @Test
    fun `valor vazio ou desconhecido volta como veio`() {
        assertEquals("", tamanhoMbParaExibir("", ptBr))
        assertEquals("?", tamanhoMbParaExibir("?", ptBr))
        assertEquals("?", tamanhoMbParaExibir("?", Locale.US))
    }

    @Test
    fun `inteiro ganha uma casa decimal`() {
        assertEquals("7,0", tamanhoMbParaExibir("7", ptBr))
        assertEquals("7.0", tamanhoMbParaExibir("7", Locale.US))
    }

    @Test
    fun `valor nao finito volta como veio`() {
        assertEquals("NaN", tamanhoMbParaExibir("NaN", ptBr))
    }
}
