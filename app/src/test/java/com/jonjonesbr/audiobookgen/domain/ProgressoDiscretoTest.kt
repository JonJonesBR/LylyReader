package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

private const val FAIXA = 48

class ProgressoDiscretoTest {

    private val lendo = SituacaoDoProgresso(
        temPercentual = true,
        cabecalhoVisivel = false,
        painelDaGuiadaVisivel = false,
        miniPlayerVisivel = false,
        selecaoAberta = false,
    )

    @Test
    fun apareceNaLeituraSilenciosaComAsBarrasOcultas() {
        assertEquals(ProgressoDiscreto.MOSTRAR, progressoDiscreto(lendo))
    }

    @Test
    fun someQuandoAsBarrasOuOAudioJaEstaoNaTela() {
        listOf(
            lendo.copy(temPercentual = false),
            lendo.copy(cabecalhoVisivel = true),
            lendo.copy(painelDaGuiadaVisivel = true),
            lendo.copy(miniPlayerVisivel = true),
        ).forEach { assertEquals(it.toString(), ProgressoDiscreto.TIRAR, progressoDiscreto(it)) }
    }

    @Test
    fun selecaoEscondeSemMexerNaFaixa() {
        assertEquals(ProgressoDiscreto.SEGURAR, progressoDiscreto(lendo.copy(selecaoAberta = true)))
        val semTexto = lendo.copy(selecaoAberta = true, temPercentual = false)
        assertEquals(ProgressoDiscreto.SEGURAR, progressoDiscreto(semTexto))
        assertEquals(FAIXA, margemDoProgressoDiscreto(ProgressoDiscreto.SEGURAR, false, FAIXA, FAIXA))
        assertEquals(0, margemDoProgressoDiscreto(ProgressoDiscreto.SEGURAR, false, 0, FAIXA))
    }

    @Test
    fun noVerticalAListaTerminaAcimaDoPercentual() {
        assertEquals(FAIXA, margemDoProgressoDiscreto(ProgressoDiscreto.MOSTRAR, false, 0, FAIXA))
        assertEquals(0, margemDoProgressoDiscreto(ProgressoDiscreto.TIRAR, false, FAIXA, FAIXA))
    }

    @Test
    fun noModoPaginasAListaNaoMudaDeTamanho() {
        ProgressoDiscreto.entries.forEach {
            assertEquals(it.name, 0, margemDoProgressoDiscreto(it, true, 0, FAIXA))
        }
    }
}
