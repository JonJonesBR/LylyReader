package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ItensDaMigracaoTest {

    private val entradas = listOf(
        EntradaDaMigracao("m:a", indice = 50, inicio = 0, fim = 0, trecho = ""),
        EntradaDaMigracao("d:b", indice = 2, inicio = 3, fim = 9, trecho = "trecho antigo"),
    )

    @Test
    fun migracaoProporcionalMantemTrechoEOffsets() {
        val itens = migrarProporcional(entradas, totalSalvo = 100, totalNovo = 50, reescalar = true)
        assertEquals("trecho antigo", itens.getValue("d:b").trecho)
        assertEquals(3, itens.getValue("d:b").inicio)
        assertEquals(9, itens.getValue("d:b").fim)
    }

    @Test
    fun semReescalarSoLimitaAFaixaDoTextoNovo() {
        // Total de outra versão do livro: o índice 50 não é reescalado, só cabe no último parágrafo (49).
        val itens = migrarProporcional(entradas, totalSalvo = 100, totalNovo = 50, reescalar = false)
        assertEquals(49, itens.getValue("m:a").indice)
        assertEquals(2, itens.getValue("d:b").indice)
    }

    @Test
    fun prefixoSeparaMarcadoresEDestaques() {
        val itens = migrarProporcional(entradas, totalSalvo = 0, totalNovo = 10, reescalar = false)
        assertEquals(setOf("a"), itensComPrefixo(itens, "m:").keys)
        assertEquals(setOf("b"), itensComPrefixo(itens, "d:").keys)
    }
}
