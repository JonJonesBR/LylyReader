package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenciaDeTrechosTest {

    @Test
    fun fracaoDoParagrafoSemModoOracoesDevolveAFracaoDoArquivo() {
        assertEquals(0.5f, fracaoDoParagrafo(false, 10, 20, 40, 0.5f), 0f)
    }

    @Test
    fun fracaoDoParagrafoNoModoOracoesOcupaAFaixaDoTrecho() {
        // Trecho de 20 chars que começa no char 10 de um parágrafo de 40: meio do trecho = 0,25 + 0,25 = 0,5.
        assertEquals(0.5f, fracaoDoParagrafo(true, 10, 20, 40, 0.5f), 0.0001f)
        // Começo do trecho cai exatamente no início da faixa.
        assertEquals(0.25f, fracaoDoParagrafo(true, 10, 20, 40, 0f), 0.0001f)
        // Fim do trecho cai no fim da faixa: 10 + 20 de 40 = 0,75.
        assertEquals(0.75f, fracaoDoParagrafo(true, 10, 20, 40, 1f), 0.0001f)
    }

    @Test
    fun entrarNoModoOracoesLigaOModo() {
        val sequencia = SequenciaDeTrechos()
        assertFalse(sequencia.modoOracoes)
        sequencia.entrar(120)
        assertTrue(sequencia.modoOracoes)
        assertEquals(120, sequencia.charsDoParagrafo)
    }

    @Test
    fun sairDeOutraGeracaoNaoMexeNaSequencia() {
        val sequencia = SequenciaDeTrechos()
        sequencia.entrar(50)
        sequencia.sair(minhaGeracao = 1, geracaoAtual = 2, limparPalavras = true)
        assertTrue(sequencia.modoOracoes)
    }

    @Test
    fun sairDaGeracaoVigenteDesligaOModoOracoes() {
        val sequencia = SequenciaDeTrechos()
        sequencia.entrar(50)
        sequencia.sair(minhaGeracao = 3, geracaoAtual = 3, limparPalavras = false)
        assertFalse(sequencia.modoOracoes)
    }

    @Test
    fun zerarDesligaOModoOracoes() {
        val sequencia = SequenciaDeTrechos()
        sequencia.entrar(50)
        sequencia.zerar()
        assertFalse(sequencia.modoOracoes)
    }

    @Test
    fun concluirOracaoSemEsperaDevolveFalso() {
        val sequencia = SequenciaDeTrechos()
        assertFalse(sequencia.concluirOracao())
    }

    @Test
    fun concluirOracaoComEsperaCriadaDevolveVerdadeiro() {
        val sequencia = SequenciaDeTrechos()
        sequencia.criarEspera()
        assertTrue(sequencia.concluirOracao())
    }

    @Test
    fun liberarEsperaNoErroSemEsperaNaoFalha() {
        val sequencia = SequenciaDeTrechos()
        sequencia.liberarEsperaNoErro()
        sequencia.criarEspera()
        sequencia.liberarEsperaNoErro()
        assertTrue(sequencia.concluirOracao())
    }

    @Test
    fun progressoNoLivroFicaEntreZeroEUm() {
        val sequencia = SequenciaDeTrechos()
        assertEquals(1f, sequencia.progressoNoLivro(1.5f), 0f)
        assertEquals(0f, sequencia.progressoNoLivro(-0.2f), 0f)
        assertEquals(0.4f, sequencia.progressoNoLivro(0.4f), 0.0001f)
    }
}
