package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviaBuscaTest {
    @Test
    fun preservaGrafiaEEspacosNosDestaques() {
        val texto = "Um CAFÉ  forte e outro café forte."
        val achados = ocorrenciasBusca(prepararParaBusca(texto), "cafe forte")
        val previa = previaBusca(texto, achados)
        assertEquals(texto, previa.texto)
        assertEquals(listOf("CAFÉ  forte", "café forte"), previa.destaques.map { previa.texto.substring(it) })
    }

    @Test
    fun recortaSemPartirEmojiEAjustaIndicesComReticencias() {
        val texto = "a".repeat(90) + "🌙" + "b".repeat(44) + "lua" + "c".repeat(79) + "🌙 e lua"
        val previa = previaBusca(texto, ocorrenciasBusca(prepararParaBusca(texto), "lua"))
        assertTrue(previa.texto.startsWith("…🌙"))
        assertTrue(previa.texto.endsWith("🌙…"))
        assertEquals("lua", previa.texto.substring(previa.destaques.single()))
    }

    @Test
    fun semDestaquesRecortaOInicioSemPartirEmoji() {
        val inicio = "a".repeat(79) + "🌙"
        assertEquals(PreviaBusca("$inicio…", emptyList()), previaBusca(inicio + "fim", emptyList()))
    }

    @Test
    fun termoMaiorQueOContextoApareceInteiro() {
        val termo = "vento ".repeat(40)
        val previa = previaBusca(termo, listOf(termo.indices))
        assertEquals(termo, previa.texto.substring(previa.destaques.single()))
    }
}
