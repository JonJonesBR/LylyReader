package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatacaoParagrafoTest {

    @Test
    fun infereTiposEstruturaisComSeguranca() {
        assertEquals(TipoParagrafo.SEPARADOR, inferirTipoParagrafo("* * *"))
        assertEquals(TipoParagrafo.SEPARADOR, inferirTipoParagrafo("— — —"))
        assertEquals(TipoParagrafo.TITULO, inferirTipoParagrafo("Capítulo 3 — A Carta"))
        assertEquals(TipoParagrafo.TITULO, inferirTipoParagrafo("IV", indiceNoCapitulo = 0))
        assertEquals(TipoParagrafo.CORPO, inferirTipoParagrafo("IV", indiceNoCapitulo = 5))
        assertEquals(TipoParagrafo.LISTA, inferirTipoParagrafo("• Primeiro item da lista"))
        assertEquals(TipoParagrafo.CORPO, inferirTipoParagrafo("— Não vou embora!"))
    }

    @Test
    fun detectaERemoveMarcadoresDeNotaSemQuebrarUnidadesDeMedida() {
        val texto = "A sala media 20 m² e era antiga[1], conforme o registro¹²."
        val spans = detectarSpansDeNota(texto)
        assertEquals(2, spans.size)
        assertEquals("[1]", texto.substring(spans[0].inicio, spans[0].fim))
        assertEquals("¹²", texto.substring(spans[1].inicio, spans[1].fim))

        assertEquals(
            "A sala media 20 m² e era antiga, conforme o registro.",
            removerMarcadoresDeNotaParaFala(texto)
        )
    }
}
