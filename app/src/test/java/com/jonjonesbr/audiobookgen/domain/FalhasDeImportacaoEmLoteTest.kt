package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FalhasDeImportacaoEmLoteTest {

    private fun falhas(quantidade: Int) = (1..quantidade).map {
        FalhaDeImportacaoEmLote("livro$it.epub", "motivo $it")
    }

    @Test
    fun montaLinhaComNomeEMotivoSeparadosPorTraco() {
        val resumo = resumirFalhasDeImportacao(listOf(FalhaDeImportacaoEmLote("dom.epub", "Arquivo vazio")))

        assertEquals(listOf("dom.epub — Arquivo vazio"), resumo.linhas)
        assertEquals(0, resumo.restantes)
    }

    @Test
    fun mostraTodasQuandoCabemNoLimite() {
        val resumo = resumirFalhasDeImportacao(falhas(10))

        assertEquals(10, resumo.linhas.size)
        assertEquals(0, resumo.restantes)
    }

    @Test
    fun cortaNoLimiteEContaOsQueFicaramDeFora() {
        val resumo = resumirFalhasDeImportacao(falhas(13))

        assertEquals(10, resumo.linhas.size)
        assertEquals("livro1.epub — motivo 1", resumo.linhas.first())
        assertEquals(3, resumo.restantes)
    }

    @Test
    fun listaVaziaNaoTemLinhasNemRestantes() {
        val resumo = resumirFalhasDeImportacao(emptyList())

        assertEquals(emptyList<String>(), resumo.linhas)
        assertEquals(0, resumo.restantes)
    }

    @Test
    fun limiteNegativoNaoQuebraENaoMostraLinhas() {
        val resumo = resumirFalhasDeImportacao(falhas(2), limite = -1)

        assertEquals(emptyList<String>(), resumo.linhas)
        assertEquals(2, resumo.restantes)
    }
}
