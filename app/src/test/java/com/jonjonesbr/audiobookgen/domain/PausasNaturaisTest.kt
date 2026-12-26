package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PausasNaturaisTest {

    @Test fun pontuacaoAntesDeQuebraDeLinhaMantemPausa() {
        assertEquals(
            PausasNaturais.aposTrecho("Sério?", aleatorio = Random(42)),
            PausasNaturais.aposTrecho("Sério?”\u00a0\r\n", aleatorio = Random(42))
        )
    }

    private fun amostras(n: Int = 200, f: (Random) -> Int): List<Int> {
        val aleatorio = Random(42)
        return List(n) { f(aleatorio) }
    }

    @Test fun `partes de uma frase longa nao ganham pausa extra em nenhuma velocidade`() {
        assertEquals(0, PausasNaturais.aposContinuacao(1f))
        assertEquals(0, PausasNaturais.aposContinuacao(2f))
        assertEquals(0, PausasNaturais.aposContinuacao(0.5f))
        assertEquals(0, PausasNaturais.aposContinuacao(10f))
    }

    @Test fun `pausa depois de ponto fica na faixa e varia`() {
        val pausas = amostras { PausasNaturais.aposTrecho("Ele saiu de casa.", aleatorio = it) }
        assertTrue(pausas.all { it in 380..650 })
        assertTrue("as pausas devem variar", pausas.toSet().size > 20)
    }

    @Test fun `reticencias pausam mais que ponto e ponto mais que virgula`() {
        val reticencias = amostras { PausasNaturais.aposTrecho("E então…", aleatorio = it) }.average()
        val ponto = amostras { PausasNaturais.aposTrecho("E então.", aleatorio = it) }.average()
        val virgula = amostras { PausasNaturais.aposTrecho("E então,", aleatorio = it) }.average()
        assertTrue(reticencias > ponto)
        assertTrue(ponto > virgula)
    }

    @Test fun `pontuacao antes de aspas e travessao conta`() {
        val pausas = amostras { PausasNaturais.aposTrecho("— Você vem? — ", aleatorio = it) }
        assertTrue(pausas.all { it in 450..750 })
    }

    @Test fun `frase longa ganha folego`() {
        val longa = "palavra ".repeat(25).trim() + "."
        val pausas = amostras { PausasNaturais.aposTrecho(longa, aleatorio = it) }
        assertTrue(pausas.all { it in 460..870 })
        assertTrue(pausas.average() > amostras { PausasNaturais.aposTrecho("Curta.", aleatorio = it) }.average())
    }

    @Test fun `fim de paragrafo pausa mais e paragrafo curto menos`() {
        val longo = "Ela atravessou a praça devagar, olhando as vitrines apagadas e os bancos vazios."
        val paragrafo = amostras { PausasNaturais.aposParagrafo(longo, aleatorio = it) }
        val curto = amostras { PausasNaturais.aposParagrafo("— Sim.", aleatorio = it) }
        assertTrue(paragrafo.all { it in 800..1300 })
        assertTrue(curto.all { it in 500..850 })
    }

    @Test fun `leitura acelerada encurta a pausa`() {
        val normal = PausasNaturais.aposTrecho("Fim.", velocidade = 1f, aleatorio = Random(7))
        val rapida = PausasNaturais.aposTrecho("Fim.", velocidade = 2f, aleatorio = Random(7))
        assertEquals(normal / 2, rapida)
    }

    @Test fun `fator de ritmo escala a pausa entre trechos`() {
        val frase = "Ela abriu a porta devagar, sem fazer barulho nenhum."
        val base = PausasNaturais.aposTrecho(frase, aleatorio = Random(7))
        val escalada = PausasNaturais.aposTrecho(frase, aleatorio = Random(7), fator = 1.9f)
        assertTrue(kotlin.math.abs(escalada - base * 1.9f) <= 1f)
    }

    @Test fun `fator de ritmo escala a pausa de fim de paragrafo`() {
        val paragrafo = "Ela abriu a porta devagar, sem fazer barulho nenhum, e saiu sem olhar para trás."
        val base = PausasNaturais.aposParagrafo(paragrafo, aleatorio = Random(3))
        val escalada = PausasNaturais.aposParagrafo(paragrafo, aleatorio = Random(3), fator = 1.45f)
        assertTrue(kotlin.math.abs(escalada - base * 1.45f) <= 1f)
    }

    @Test fun `fator 1 nao muda a pausa`() {
        val frase = "Ela abriu a porta devagar, sem fazer barulho nenhum."
        assertEquals(
            PausasNaturais.aposTrecho(frase, aleatorio = Random(11)),
            PausasNaturais.aposTrecho(frase, aleatorio = Random(11), fator = 1f)
        )
    }

    @Test fun `pausa de continuacao nao recebe fator`() {
        assertEquals(PausasNaturais.PAUSA_CONTINUACAO_MS, PausasNaturais.aposContinuacao())
    }

    @Test fun `o fator entra antes da velocidade`() {
        val frase = "Ela abriu a porta devagar, sem fazer barulho nenhum."
        val umX = PausasNaturais.aposTrecho(frase, velocidade = 1f, aleatorio = Random(5), fator = 1.9f)
        val doisX = PausasNaturais.aposTrecho(frase, velocidade = 2f, aleatorio = Random(5), fator = 1.9f)
        assertTrue(kotlin.math.abs(doisX - umX / 2) <= 1)
    }

    @Test fun `titulo pausa mais que paragrafo curto e separador gera silencio natural`() {
        val titulo = amostras {
            PausasNaturais.aposParagrafo("Capítulo 1", aleatorio = it, tipo = TipoParagrafo.TITULO)
        }
        val corpoCurto = amostras {
            PausasNaturais.aposParagrafo("Capítulo 1", aleatorio = it, tipo = TipoParagrafo.CORPO)
        }
        val separador = amostras { PausasNaturais.pausaDeSeparador(aleatorio = it) }
        assertTrue(titulo.all { it in 1050..1550 })
        assertTrue(titulo.average() > corpoCurto.average())
        assertTrue(separador.all { it in 1100..1600 })
    }
}
