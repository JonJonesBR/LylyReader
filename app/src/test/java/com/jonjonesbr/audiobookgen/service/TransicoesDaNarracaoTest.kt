package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransicoesDaNarracaoTest {
    @Test fun contaPausaEExcessoEntreParagrafos() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()

        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.PARAGRAFO, 820, 300, 520),
            roteiro.avancar(820)
        )
    }

    @Test fun pausaMaisLongaQueIntervaloNaoGeraExcessoNegativo() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()

        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.PARAGRAFO, 200, 300, 0),
            roteiro.avancar(200)
        )
    }

    @Test fun ignoraComandosIntermediariosGeracaoIncompativelESaltoDeIndice() {
        val seguinte = Roteiro().seguinte
        val posicoesInvalidas = listOf(
            seguinte.copy(comandos = seguinte.comandos + 1),
            seguinte.copy(geracao = seguinte.geracao + 1),
            seguinte.copy(indice = seguinte.indice + 1)
        )

        posicoesInvalidas.forEach { invalida ->
            val roteiro = Roteiro()
            roteiro.concluirPrimeiro()
            assertNull(roteiro.avancar(820, invalida))
        }
    }

    @Test fun ignoraInicioAnteriorAoFim() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()
        assertNull(roteiro.avancar(-1))
    }

    @Test fun viradaDeCapituloContaUmaVez() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()
        val capituloSeguinte = roteiro.seguinte.copy(capitulo = 1)

        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.CAPITULO, 820, 300, 520),
            roteiro.avancar(820, capituloSeguinte)
        )
        assertNull(roteiro.transicoes.iniciar(capituloSeguinte))
    }

    @Test fun preservaIntervaloQuandoCapituloOuPausaSaoDesconhecidos() {
        for (capitulo in listOf(null, -1)) {
            val roteiro = Roteiro()
            roteiro.concluirPrimeiro(pausaMs = null)

            assertEquals(
                MedidaDeTransicao(TipoDeTransicao.DESCONHECIDA, 820, pausaMs = null, excessoMs = null),
                roteiro.avancar(820, roteiro.seguinte.copy(capitulo = capitulo))
            )
        }
    }

    @Test fun saltoManualMedeDoPedidoAoInicioSemUsarFimAnterior() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()
        roteiro.avancarRelogio(820)
        val destino = roteiro.seguinte.copy(capitulo = 1)
        roteiro.transicoes.preparar(destino, automatico = false, saltoDeCapitulo = true)
        roteiro.avancarRelogio(250)

        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.SALTO_CAPITULO, 250, pausaMs = null, excessoMs = null),
            roteiro.transicoes.iniciar(destino)
        )
        assertNull(roteiro.transicoes.iniciar(destino))
    }

    @Test fun avancoManualDeUmParagrafoNaoViraMedidaAutomatica() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()

        roteiro.transicoes.preparar(roteiro.seguinte, automatico = false, saltoDeCapitulo = false)
        assertNull(roteiro.transicoes.iniciar(roteiro.seguinte))
    }

    @Test fun invalidaAntesDoPrimeiroAudioSemReclassificarOProximoComoPrimeiro() {
        val roteiro = Roteiro()
        roteiro.transicoes.preparar(roteiro.primeiro, automatico = false, saltoDeCapitulo = false)
        roteiro.transicoes.invalidar()
        assertNull(roteiro.transicoes.iniciar(roteiro.primeiro))
        roteiro.transicoes.terminar(roteiro.primeiro, roteiro.agoraNs, 300)

        assertNull(roteiro.avancar(820))
    }

    @Test fun pausaEntreFimEInicioDescartaFronteiraPendente() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()

        roteiro.transicoes.preparar(roteiro.seguinte, automatico = true, saltoDeCapitulo = false)
        roteiro.transicoes.invalidar()
        roteiro.avancarRelogio(820)
        assertNull(roteiro.transicoes.iniciar(roteiro.seguinte))
    }

    @Test fun descartaComandoRejeitadoEntrePedidoEInicio() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()
        roteiro.transicoes.preparar(roteiro.seguinte, automatico = true, saltoDeCapitulo = false)
        roteiro.avancarRelogio(820)

        val tocando = roteiro.seguinte.copy(comandos = roteiro.seguinte.comandos + 1)
        assertNull(roteiro.transicoes.iniciar(tocando))
    }

    @Test fun trocaDeLivroEEncerramentoReiniciamAPrimeiraMedicao() {
        val roteiro = Roteiro()
        roteiro.concluirPrimeiro()

        roteiro.transicoes.reiniciar() // Próximo livro lê em sequência no mesmo manager.
        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.PRIMEIRO_PLAY, 250, pausaMs = null, excessoMs = null),
            roteiro.avancar(250)
        )
        roteiro.transicoes.terminar(roteiro.seguinte, roteiro.agoraNs, 300)

        roteiro.transicoes.reiniciar() // Encerramento e novo play.
        assertEquals(
            MedidaDeTransicao(TipoDeTransicao.PRIMEIRO_PLAY, 250, pausaMs = null, excessoMs = null),
            roteiro.avancar(250)
        )
    }

    private class Roteiro {
        var agoraNs = 0L
            private set
        val transicoes = TransicoesDaNarracao { agoraNs }
        val primeiro = PosicaoDaNarracao(indice = 8, capitulo = 0, geracao = 20, comandos = 40)
        val seguinte = PosicaoDaNarracao(indice = 9, capitulo = 0, geracao = 21, comandos = 41)

        fun concluirPrimeiro(pausaMs: Int? = 300) {
            transicoes.preparar(primeiro, automatico = false, saltoDeCapitulo = false)
            avancarRelogio(250)
            assertEquals(
                MedidaDeTransicao(TipoDeTransicao.PRIMEIRO_PLAY, 250, pausaMs = null, excessoMs = null),
                transicoes.iniciar(primeiro)
            )
            avancarRelogio(1_000)
            transicoes.terminar(primeiro, agoraNs, pausaMs)
        }

        fun avancar(intervaloMs: Long, posicao: PosicaoDaNarracao = seguinte): MedidaDeTransicao? {
            transicoes.preparar(posicao, automatico = true, saltoDeCapitulo = false)
            avancarRelogio(intervaloMs)
            return transicoes.iniciar(posicao)
        }

        fun avancarRelogio(ms: Long) {
            agoraNs += ms * NS_POR_MS
        }
    }

    private companion object {
        const val NS_POR_MS = 1_000_000L
    }
}
