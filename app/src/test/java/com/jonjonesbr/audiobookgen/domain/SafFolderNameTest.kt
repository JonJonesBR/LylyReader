package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SafFolderNameTest {

    private val generico = "Pasta"

    @Test
    fun `pega o ultimo segmento depois do volume`() {
        assertEquals("Audiobooks", nomePastaSaf("primary:Music/Audiobooks", generico))
    }

    @Test
    fun `volume com id de cartao devolve o nome da pasta`() {
        assertEquals("Livros", nomePastaSaf("1234-ABCD:Livros", generico))
    }

    @Test
    fun `raiz do volume usa o nome generico`() {
        assertEquals(generico, nomePastaSaf("primary:", generico))
        assertEquals(generico, nomePastaSaf("primary:Music/", generico))
    }

    @Test
    fun `dois pontos dentro do nome da pasta ficam no nome`() {
        assertEquals("Pasta:com:dois-pontos", nomePastaSaf("primary:Pasta:com:dois-pontos", generico))
    }

    @Test
    fun `sem dois pontos ou sem path usa o nome generico`() {
        assertEquals(generico, nomePastaSaf("semdoispontos", generico))
        assertEquals(generico, nomePastaSaf(null, generico))
    }
}
