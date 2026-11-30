package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InicioRapidoEdgeTest {

    @Test
    fun vazioOuPontuacaoOuParagrafoCurtoNaoDivide() {
        assertNull(InicioRapidoEdge.dividir(""))
        assertNull(InicioRapidoEdge.dividir("   \n\t  "))
        assertNull(InicioRapidoEdge.dividir("... ?! — "))
        assertNull(InicioRapidoEdge.dividir("Primeira frase curta. Segunda frase curta."))
    }

    @Test
    fun fraseUnicaLongaNaoDivide() {
        val fraseUnica = "Esta é uma única frase muito longa que ultrapassa duzentos caracteres " +
            "sem nenhum ponto final intermediário para quebrar o fluxo natural da leitura guiada " +
            "mesmo quando o texto continua descrevendo detalhes da cena."
        assertTrue(fraseUnica.length >= InicioRapidoEdge.MIN_PARAGRAFO_CHARS)
        assertNull(InicioRapidoEdge.dividir(fraseUnica))
    }

    @Test
    fun paragrafoLongoComDuasFrasesDivideComOffsetsExatos() {
        val f1 = "A manhã começou clara sobre o vale tranquilo e silencioso."
        val f2 = "Logo depois as pessoas abriram as janelas para sentir a brisa fresca " +
            "que descia das montanhas distantes anunciando um dia agradável."
        val paragrafo = "$f1  $f2"

        val divisao = InicioRapidoEdge.dividir(paragrafo)
        assertNotNull(divisao)
        assertEquals(f1, divisao!!.primeira.texto)
        assertEquals(0, divisao.primeira.charsAcumulados)
        assertEquals(f2, divisao.restante.texto)
        assertEquals(paragrafo.indexOf(f2), divisao.restante.charsAcumulados)
    }

    @Test
    fun naoQuebraEmAbreviacoesNemReticencias() {
        val f1 = "O Dr. Silva e a Sra. Costa visitaram o centro histórico na tarde chuvosa de sexta-feira..."
        val f2 = "Ao chegar lá perceberam que o museu principal ainda estava aberto para " +
            "os visitantes daquela região inteira."
        val paragrafo = "$f1 $f2"

        val divisao = InicioRapidoEdge.dividir(paragrafo)
        assertNotNull(divisao)
        assertEquals(f1, divisao!!.primeira.texto)
        assertEquals(f2, divisao.restante.texto)
    }

    @Test
    fun travessaoCurtoAntesDeUnicaFraseLongaNaoDivide() {
        val paragrafo = "— Sim! " +
            "Ela respondeu imediatamente com voz firme enquanto fechava o caderno antigo sobre a mesa " +
            "de madeira escura da sala silenciosa onde todos aguardavam."
        assertNull(InicioRapidoEdge.dividir(paragrafo))
    }

    @Test
    fun travessaoCurtoAgrupaComSegundaFraseQuandoHaTerceiraLonga() {
        val f1 = "— Sim!"
        val f2 = "— respondeu ela abrindo a porta devagar."
        val f3 = "Lá fora o vento soprava entre as árvores do jardim antigo e trazia o som distante " +
            "do rio cristalino que cortava toda a propriedade silenciosa."
        val paragrafo = "$f1 $f2 $f3"

        assertTrue(paragrafo.length >= InicioRapidoEdge.MIN_PARAGRAFO_CHARS)
        val divisao = InicioRapidoEdge.dividir(paragrafo)
        assertNotNull(divisao)
        assertEquals("$f1 $f2", divisao!!.primeira.texto)
        assertEquals(f3, divisao.restante.texto)
        assertEquals(paragrafo.indexOf(f3), divisao.restante.charsAcumulados)
    }

    @Test
    fun sobraSoDePontuacaoNaoDivide() {
        val f1 = "Uma primeira frase bastante extensa e detalhada para ultrapassar com folga o limite " +
            "mínimo exigido para o parágrafo inteiro na leitura guiada durante a verificação automática!"
        val paragrafo = "$f1 \"...\""
        assertTrue(paragrafo.length >= InicioRapidoEdge.MIN_PARAGRAFO_CHARS)
        assertNull(InicioRapidoEdge.dividir(paragrafo))
    }
}
