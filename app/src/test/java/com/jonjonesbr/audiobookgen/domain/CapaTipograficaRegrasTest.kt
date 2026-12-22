package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapaTipograficaRegrasTest {

    @Test
    fun `a cor e sempre da paleta e estavel para o mesmo id`() {
        listOf("a", "72e463696e08fc3b", "", "gutenberg-1", "ÿ").forEach { id ->
            assertTrue(corDaCapa(id) in PALETA_CAPAS)
            assertEquals(corDaCapa(id), corDaCapa(id))
        }
    }

    @Test
    fun `ids diferentes usam mais de uma cor`() {
        val cores = (1..40).map { corDaCapa("livro-$it") }.toSet()
        assertTrue(cores.size > 3)
    }

    @Test
    fun `titulo mais longo usa letra menor`() {
        assertTrue(tamanhoRelativoDoTitulo("Dom Casmurro") > tamanhoRelativoDoTitulo("A".repeat(40)))
        assertTrue(tamanhoRelativoDoTitulo("A".repeat(40)) > tamanhoRelativoDoTitulo("A".repeat(70)))
    }

    @Test
    fun `titulo so ocupa as linhas que cabem na altura`() {
        // Capa de 100 px de largura, letra de 14 px na Literata: linhas de uns 22 px.
        val bases = intArrayOf(22, 44, 66, 88, 108)
        assertEquals(5, linhasQueCabem(bases, 130f)) // 2:3 sem autor
        assertEquals(4, linhasQueCabem(bases, 107f)) // 2:3 com autor de duas linhas: a 5ª passaria do filete
        assertEquals(2, linhasQueCabem(bases, 57f)) // quadrada com autor de duas linhas
        assertEquals(1, linhasQueCabem(bases, 0f))
    }
}
