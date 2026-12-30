package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class PausasDaGuiadaTest {

    @Test
    fun pausaAposTrechoSegueAsPausasNaturaisComOMesmoSorteio() {
        val trecho = "Ela saiu sem dizer nada, e ninguém a seguiu pela rua."
        assertEquals(
            PausasNaturais.aposTrecho(trecho, 1.2f, aleatorio = Random(11), fator = 1.5f),
            pausaAposTrecho(trecho, 1.2f, 1.5f, Random(11))
        )
    }

    @Test
    fun pausaAposParagrafoSegueAsPausasNaturaisDeCadaTipo() {
        val texto = "Ela saiu sem dizer nada."
        TipoParagrafo.values().forEach { tipo ->
            assertEquals(
                PausasNaturais.aposParagrafo(texto, 0.8f, aleatorio = Random(5), fator = 0.9f, tipo = tipo),
                pausaAposParagrafo(texto, 0.8f, 0.9f, tipo, Random(5))
            )
        }
    }

    @Test
    fun tipoEfetivoDeSemParagrafoEhCorpo() {
        assertEquals(TipoParagrafo.CORPO, tipoEfetivoDe(null))
    }

    @Test
    fun tipoEfetivoDeMantemOTipoJaDefinidoNoParagrafo() {
        assertEquals(TipoParagrafo.TITULO, tipoEfetivoDe(Paragrafo("Capítulo I", 0, 0, TipoParagrafo.TITULO)))
    }
}
