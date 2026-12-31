package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenExibidoTest {

    @Test
    fun `texto vazio ou so de separadores nao tem tokens`() {
        assertEquals(emptyList<TokenExibido>(), tokenizarExibido(""))
        assertEquals(emptyList<TokenExibido>(), tokenizarExibido("  -— – "))
    }

    @Test
    fun `pontuacao colada fica fora do token`() {
        val token = tokenizarExibido("(entre), ").single()
        assertEquals(1 until 6, token.intervalo)
        assertEquals("entre", token.chave)
        assertFalse(token.expansivel)
    }

    @Test
    fun `travessoes e hifen separam palavras`() {
        val tokens = tokenizarExibido("palavra—outra guarda-chuva")
        assertEquals(listOf("palavra", "outra", "guarda", "chuva"), tokens.map { it.chave })
        assertEquals(0 until 7, tokens[0].intervalo)
    }

    @Test
    fun `link e email nao se separam no hifen e sao expansiveis`() {
        val link = tokenizarExibido("https://exemplo-site.com").single()
        assertTrue(link.expansivel)
        val email = tokenizarExibido("a-b@x.com.").single()
        assertEquals(0 until 9, email.intervalo)
        assertTrue(email.expansivel)
    }

    @Test
    fun `www vira chave de letras e digitos e e expansivel`() {
        val token = tokenizarExibido("www.exemplo.com.br").single()
        assertEquals("wwwexemplocombr", token.chave)
        assertTrue(token.expansivel)
    }

    @Test
    fun `abreviacao com ponto e as conhecidas sao expansiveis`() {
        val sr = tokenizarExibido("Sr.").single()
        assertEquals("sr", sr.chave)
        assertEquals(0 until 2, sr.intervalo)
        assertTrue(sr.expansivel)
        assertTrue(tokenizarExibido("etc.").single().expansivel)
        assertTrue(tokenizarExibido("Dr").single().expansivel)
        assertFalse(tokenizarExibido("Silva.").single().expansivel)
    }

    @Test
    fun `numero e simbolo tornam o token expansivel`() {
        val porcento = tokenizarExibido("50%").single()
        assertEquals("50", porcento.chave)
        assertTrue(porcento.expansivel)
        assertTrue(tokenizarExibido("2024").single().expansivel)
        assertFalse(tokenizarExibido("Brasil").single().expansivel)
    }

    @Test
    fun `chave ignora maiusculas e acentos`() {
        assertEquals(listOf("acao", "expansao"), tokenizarExibido("Ação EXPANSÃO").map { it.chave })
    }

    @Test
    fun `normalizarChave tira acento, pontuacao e maiusculas`() {
        assertEquals("acao", normalizarChave("Ação!"))
        assertEquals("naosei", normalizarChave("Não—sei"))
        assertEquals("50", normalizarChave("50%"))
        assertEquals("", normalizarChave(""))
    }
}
