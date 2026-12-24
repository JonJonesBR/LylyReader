package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("MagicNumber")
class MapeadorPalavraEdgeTest {

    @Test
    fun textoIdenticoMapeiaCadaPalavraNosOffsetsExatos() {
        val texto = "Olá mundo tranquilo"
        val marcas = listOf(
            MarcaPalavraEdge(50, 250, "Olá"),
            MarcaPalavraEdge(270, 500, "mundo"),
            MarcaPalavraEdge(520, 900, "tranquilo")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(3, sincronizadas.size)
        assertEquals("Olá", texto.substring(sincronizadas[0].intervalo))
        assertEquals("mundo", texto.substring(sincronizadas[1].intervalo))
        assertEquals("tranquilo", texto.substring(sincronizadas[2].intervalo))
    }

    @Test
    fun ignoraTravessoesAspasEPontuacaoSemDesalinhar() {
        val texto = "— \"Sim!\", respondeu ela, devagar."
        val marcas = listOf(
            MarcaPalavraEdge(0, 200, "Sim"),
            MarcaPalavraEdge(350, 400, ","),
            MarcaPalavraEdge(420, 750, "respondeu"),
            MarcaPalavraEdge(770, 950, "ela"),
            MarcaPalavraEdge(1100, 1450, "devagar")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(4, sincronizadas.size)
        assertEquals("Sim", texto.substring(sincronizadas[0].intervalo))
        assertEquals("respondeu", texto.substring(sincronizadas[1].intervalo))
        assertEquals("ela", texto.substring(sincronizadas[2].intervalo))
        assertEquals("devagar", texto.substring(sincronizadas[3].intervalo))
    }

    @Test
    fun mapeiaAbreviacaoENumeroExpandidoSemPerderRestoDaFrase() {
        val texto = "O Dr. Silva tinha 25 anos."
        val marcas = listOf(
            MarcaPalavraEdge(0, 80, "O"),
            MarcaPalavraEdge(90, 320, "doutor"),
            MarcaPalavraEdge(330, 620, "Silva"),
            MarcaPalavraEdge(630, 850, "tinha"),
            MarcaPalavraEdge(860, 1050, "vinte"),
            MarcaPalavraEdge(1060, 1140, "e"),
            MarcaPalavraEdge(1150, 1380, "cinco"),
            MarcaPalavraEdge(1400, 1700, "anos")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(6, sincronizadas.size)
        assertEquals("O", texto.substring(sincronizadas[0].intervalo))
        assertEquals("Dr", texto.substring(sincronizadas[1].intervalo))
        assertEquals("Silva", texto.substring(sincronizadas[2].intervalo))
        assertEquals("tinha", texto.substring(sincronizadas[3].intervalo))
        assertEquals("25", texto.substring(sincronizadas[4].intervalo))
        assertEquals(860L, sincronizadas[4].inicioMs)
        assertEquals(1380L, sincronizadas[4].fimMs)
        assertEquals("anos", texto.substring(sincronizadas[5].intervalo))
    }

    @Test
    fun aplicaDeslocamentoE1aParaRestanteDoParagrafo() {
        val abertura = "Primeira frase."
        val restante = "Segunda frase."
        val paragrafo = "$abertura $restante"
        val deslocamento = paragrafo.indexOf(restante)

        val sincronizadas = MapeadorPalavraEdge.mapear(
            textoExibido = restante,
            marcas = listOf(
                MarcaPalavraEdge(0, 300, "Segunda"),
                MarcaPalavraEdge(320, 650, "frase")
            ),
            deslocamentoBase = deslocamento
        )

        assertEquals(2, sincronizadas.size)
        assertEquals("Segunda", paragrafo.substring(sincronizadas[0].intervalo))
        assertEquals("frase", paragrafo.substring(sincronizadas[1].intervalo))
    }

    @Test
    fun listaVaziaOuSoPontuacaoRetornaVazio() {
        assertTrue(MapeadorPalavraEdge.mapear("Olá mundo", emptyList()).isEmpty())
        assertTrue(MapeadorPalavraEdge.mapear("...", listOf(MarcaPalavraEdge(0, 100, "x"))).isEmpty())
    }

    @Test
    fun buscaBinariaPorInstanteCobreAntesDuranteEntreEApos() {
        val palavras = listOf(
            PalavraSincronizada(100, 300, 0..2),
            PalavraSincronizada(380, 600, 4..8),
            PalavraSincronizada(1200, 1500, 10..15)
        )

        // Antes da 1ª palavra
        assertNull(MapeadorPalavraEdge.palavraNoInstante(palavras, 50))
        // Durante cada palavra
        assertEquals(0..2, MapeadorPalavraEdge.palavraNoInstante(palavras, 100))
        assertEquals(0..2, MapeadorPalavraEdge.palavraNoInstante(palavras, 250))
        assertEquals(4..8, MapeadorPalavraEdge.palavraNoInstante(palavras, 450))
        // Micro-gap <= 120ms mantém a palavra anterior sem piscar
        assertEquals(0..2, MapeadorPalavraEdge.palavraNoInstante(palavras, 350))
        // Pausa longa entre palavras (> 120ms) retorna null
        assertNull(MapeadorPalavraEdge.palavraNoInstante(palavras, 900))
        // Após a última palavra
        assertNull(MapeadorPalavraEdge.palavraNoInstante(palavras, 1600))
        // Lista vazia
        assertNull(MapeadorPalavraEdge.palavraNoInstante(emptyList(), 200))
    }

    @Test
    fun parseMarcasJsonLeArrayComAcentosEscapesEPontuacao() {
        val json = """
            [
              {"inicio_ms": 10, "fim_ms": 220, "texto": "Ol\u00e1"},
              {"inicio_ms": 250, "fim_ms": 540, "texto": "\"mundo\""}
            ]
        """.trimIndent()

        val marcas = MapeadorPalavraEdge.parseMarcasJson(json)
        assertEquals(
            listOf(
                MarcaPalavraEdge(10L, 220L, "Olá"),
                MarcaPalavraEdge(250L, 540L, "\"mundo\"")
            ),
            marcas
        )
    }

    @Test
    fun palavrasComHifenETravessaoRecebemDestaqueUmAUmQuandoEdgeSeparaTokens() {
        val texto = "Ela disse-lhe do guarda-chuva e palavra—outra–fim."
        val marcas = listOf(
            MarcaPalavraEdge(0, 150, "Ela"),
            MarcaPalavraEdge(160, 320, "disse"),
            MarcaPalavraEdge(330, 450, "lhe"),
            MarcaPalavraEdge(460, 560, "do"),
            MarcaPalavraEdge(570, 760, "guarda"),
            MarcaPalavraEdge(770, 960, "chuva"),
            MarcaPalavraEdge(970, 1020, "e"),
            MarcaPalavraEdge(1030, 1250, "palavra"),
            MarcaPalavraEdge(1260, 1480, "outra"),
            MarcaPalavraEdge(1490, 1650, "fim")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(
            listOf("Ela", "disse", "lhe", "do", "guarda", "chuva", "e", "palavra", "outra", "fim"),
            sincronizadas.map { texto.substring(it.intervalo) }
        )
    }

    @Test
    fun palavraHifenizadaNaoQuebraSeEdgeEmitirMarcaUnicaComOuSemHifen() {
        val texto = "Ele disse-lhe e pegou o guarda-chuva antigo."
        val marcas = listOf(
            MarcaPalavraEdge(0, 120, "Ele"),
            MarcaPalavraEdge(130, 380, "disse-lhe"),
            MarcaPalavraEdge(390, 440, "e"),
            MarcaPalavraEdge(450, 620, "pegou"),
            MarcaPalavraEdge(630, 680, "o"),
            MarcaPalavraEdge(690, 980, "guardachuva"),
            MarcaPalavraEdge(990, 1200, "antigo")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(
            listOf("Ele", "disse-lhe", "e", "pegou", "o", "guarda-chuva", "antigo"),
            sincronizadas.map { texto.substring(it.intervalo) }
        )
    }

    @Test
    fun mapeadorAcompanhaPalavraComTextoOriginal() {
        // A tela mostra "Dr." e "R$ 15"; a voz fala "doutor" e "quinze reais". O destaque fica no texto da tela.
        val texto = "O Dr. Lima pagou R$ 15."
        val marcas = listOf(
            MarcaPalavraEdge(0, 50, "O"),
            MarcaPalavraEdge(60, 300, "doutor"),
            MarcaPalavraEdge(310, 500, "Lima"),
            MarcaPalavraEdge(510, 700, "pagou"),
            MarcaPalavraEdge(710, 900, "quinze"),
            MarcaPalavraEdge(910, 1100, "reais")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(
            listOf("O", "Dr", "Lima", "pagou", "R$ 15"),
            sincronizadas.map { texto.substring(it.intervalo) }
        )
        assertEquals(710L, sincronizadas.last().inicioMs)
        assertEquals(1100L, sincronizadas.last().fimMs)
    }

    @Test
    fun linkComHifensNaoPrendeODestaque() {
        val texto = "Veja https://x.org/um-livro-muito-bom-de-ler hoje cedo—e ria."
        val marcas = listOf("Veja", "link", "hoje", "cedo", "e", "ria")
            .mapIndexed { i, palavra -> MarcaPalavraEdge(i * 100L, i * 100L + 90, palavra) }

        assertEquals(
            listOf("Veja", "https://x.org/um-livro-muito-bom-de-ler", "hoje", "cedo", "e", "ria"),
            MapeadorPalavraEdge.mapear(texto, marcas).map { texto.substring(it.intervalo) }
        )
    }

    @Test
    fun linkNaFalaDestacaUrlNaTela() {
        // Na fala o link vira "link"; na tela, o destaque cobre a URL inteira.
        val texto = "Veja https://exemplo.org/a."
        val marcas = listOf(
            MarcaPalavraEdge(0, 100, "Veja"),
            MarcaPalavraEdge(110, 300, "link")
        )

        val sincronizadas = MapeadorPalavraEdge.mapear(texto, marcas)
        assertEquals(
            listOf("Veja", "https://exemplo.org/a"),
            sincronizadas.map { texto.substring(it.intervalo) }
        )
    }
}
