package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ReescalaPosicaoLeituraTest {

    @Test
    fun mantemPosicaoQuandoOTotalNaoMudou() {
        assertEquals(5, reescalarPosicaoLeitura(5, 100, 100))
    }

    @Test
    fun mantemPosicaoSemPosicaoGravadaOuSemTotalSalvo() {
        assertEquals(-1, reescalarPosicaoLeitura(-1, 100, 50))
        assertEquals(5, reescalarPosicaoLeitura(5, 0, 50))
    }

    @Test
    fun dobraAPosicaoQuandoOLivroDobraDeParagrafos() {
        assertEquals(20, reescalarPosicaoLeitura(10, 100, 200))
    }

    @Test
    fun reduzAPosicaoQuandoOLivroTemMenosParagrafos() {
        assertEquals(25, reescalarPosicaoLeitura(50, 100, 50))
    }

    @Test
    fun arredondaPeloMaisProximo() {
        assertEquals(1, reescalarPosicaoLeitura(1, 3, 2))
    }

    @Test
    fun ultimoParagrafoVaiParaOUltimoDoTotalAtual() {
        assertEquals(199, reescalarPosicaoLeitura(99, 100, 200))
        assertEquals(49, reescalarPosicaoLeitura(99, 100, 50))
    }

    @Test
    fun primeiroParagrafoContinuaNoPrimeiro() {
        assertEquals(0, reescalarPosicaoLeitura(0, 100, 37))
    }

    @Test
    fun limitaAoUltimoParagrafoDoTotalAtual() {
        assertEquals(9, reescalarPosicaoLeitura(100, 100, 10))
    }

    @Test
    fun totalAtualDeUmParagrafoDaZero() {
        assertEquals(0, reescalarPosicaoLeitura(5, 100, 1))
    }

    @Test
    fun reindexaTodosOsItensDoLivroNaMesmaOrdem() {
        val marcas = listOf(0, 50, 99)
        val migradas = reindexarItensDoLivro(marcas, { it }, { _, nova -> nova }, 100, 200)
        assertEquals(listOf(0, 101, 199), migradas)
    }

    @Test
    fun naoEstouraComTotaisGrandes() {
        assertEquals(1_999_999_999, reescalarPosicaoLeitura(1_500_000_000, 1_000_000_000, 2_000_000_000))
    }
}
