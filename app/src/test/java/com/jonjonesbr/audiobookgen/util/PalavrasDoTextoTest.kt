package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Test

class PalavrasDoTextoTest {

    @Test
    fun mantemAOrdemESemPontuacao() {
        assertEquals(listOf("Olá", "disse", "João"), palavrasDoTexto("— Olá! — disse “João”..."))
    }

    @Test
    fun naoRepeteIgnorandoCaixa() {
        assertEquals(listOf("A", "vila", "e"), palavrasDoTexto("A vila e a VILA"))
    }

    @Test
    fun mantemHifenEApostrofoSoNoMeio() {
        assertEquals(
            listOf("guarda-chuva", "d'água", "O’Brien", "fim"),
            palavrasDoTexto("'guarda-chuva' d'água, O’Brien - fim-"),
        )
    }

    @Test
    fun descartaNumerosPurosMasNaoOsComLetra() {
        assertEquals(listOf("Em", "o", "R2-D2", "3º"), palavrasDoTexto("Em 1984, o R2-D2: 3º 10-20 3,14"))
    }

    @Test
    fun mantemAcentoDecomposto() {
        assertEquals(listOf("cafe\u0301"), palavrasDoTexto("cafe\u0301."))
    }

    @Test
    fun semPalavraDevolveListaVazia() {
        assertEquals(emptyList<String>(), palavrasDoTexto("* * * — 12 ..."))
    }
}
