package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class RemapeamentoDeFalasTest {

    private val antigos = listOf("Ana disse “oi”.", "Sem fala aqui.")
    private val exatosTodos = listOf(true, true)

    @Test
    fun falaMigraQuandoONumeroDeFalasEIgual() {
        // O texto novo mudou, mas continua com uma fala: a correção de Ana segue para o novo parágrafo.
        val novos = listOf("Ana disse “oi” e saiu.", "Sem fala aqui.")
        val resultado = remapearFalas(mapOf((0 to 1) to "Ana"), antigos, novos, listOf(0, 1), exatosTodos)
        assertEquals(mapOf((0 to 1) to "Ana"), resultado)
    }

    @Test
    fun falaDescartadaQuandoMuda() {
        // Agora o parágrafo tem duas falas: a numeração não bate mais, então a correção é descartada.
        val novos = listOf("Ana disse “oi” e “tchau”.", "Sem fala aqui.")
        val resultado = remapearFalas(mapOf((0 to 1) to "Ana"), antigos, novos, listOf(0, 1), exatosTodos)
        assertEquals(emptyMap<Pair<Int, Int>, String>(), resultado)
    }

    @Test
    fun falaSeguePeloMapaQuandoOParagrafoMudaDeLugar() {
        // Parágrafo antigo 1 caiu no novo 2 (o 1 virou vazio): a fala do antigo 1 vai para o novo 2.
        val novos = listOf("Ana disse “oi”.", "Texto novo.", "Ana disse “oi”.")
        val antigosComFala = listOf("Ana disse “oi”.", "Ana disse “oi”.")
        val resultado = remapearFalas(mapOf((1 to 1) to "Ana"), antigosComFala, novos, listOf(0, 2), exatosTodos)
        assertEquals(mapOf((2 to 1) to "Ana"), resultado)
    }

    @Test
    fun semCorrespondenciaExataNaoMigraFala() {
        // O mesmo parágrafo bruto não existe no novo: o mapa aponta um parágrafo parecido, mas a fala não vai.
        val novos = listOf("Ana disse “oi” e saiu.", "Sem fala aqui.")
        val resultado = remapearFalas(mapOf((0 to 1) to "Ana"), antigos, novos, listOf(0, 1), listOf(false, true))
        assertEquals(emptyMap<Pair<Int, Int>, String>(), resultado)
    }

    @Test
    fun aliasesSaoPreservados() {
        val edicoes = SpeakerEdits(aliases = mapOf("Kote" to "Kvothe"), lines = mapOf((0 to 1) to "Ana"))
        val novos = listOf("Ana disse “oi” e saiu.", "Sem fala aqui.")
        val migradas = migrarEdicoesDeFalas(edicoes, antigos, novos, listOf(0, 1), exatosTodos)
        assertEquals(mapOf("Kote" to "Kvothe"), migradas.aliases)
        assertEquals(mapOf((0 to 1) to "Ana"), migradas.lines)
    }

    @Test
    fun paragrafoSemTextoNovoNaoMigraFala() {
        val resultado = remapearFalas(mapOf((5 to 1) to "Ana"), antigos, antigos, listOf(0, 1), exatosTodos)
        assertEquals(emptyMap<Pair<Int, Int>, String>(), resultado)
    }

    @Test
    fun recortarTrechoNaoPassaDoTexto() {
        assertEquals("Lima", recortarTrecho("Dr. Lima chegou.", 4, 8))
        assertEquals("", recortarTrecho("curto", 10, 20))
    }
}
