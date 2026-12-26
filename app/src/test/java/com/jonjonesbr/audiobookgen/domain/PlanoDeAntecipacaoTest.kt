package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanoDeAntecipacaoTest {

    @Test
    fun semNenhumParagrafoPreparadoPreparaMesmoComMuitoAudio() {
        assertTrue(PlanoDeAntecipacao.devePreparar(99f, 0))
    }

    @Test
    fun umPreparadoComPoucoAudioPreparaMais() {
        assertTrue(PlanoDeAntecipacao.devePreparar(3f, 1))
    }

    @Test
    fun umPreparadoComOrcamentoCheioNaoPreparaMais() {
        assertFalse(PlanoDeAntecipacao.devePreparar(25f, 1))
    }

    @Test
    fun quatroPreparadosNaoPreparamMaisMesmoComPoucoAudio() {
        assertFalse(PlanoDeAntecipacao.devePreparar(5f, 4))
    }

    @Test
    fun tresPreparadosComAudioAbaixoDoOrcamentoPreparamMais() {
        assertTrue(PlanoDeAntecipacao.devePreparar(24.9f, 3))
    }

    @Test
    fun tresPreparadosNoOrcamentoNaoPreparamMais() {
        assertFalse(PlanoDeAntecipacao.devePreparar(25f, 3))
    }

    @Test
    fun estimativaPorLetrasUsaDezLetrasPorSegundo() {
        assertEquals(10f, PlanoDeAntecipacao.estimarSegundosPorLetras(100), 0.0001f)
        assertEquals(0f, PlanoDeAntecipacao.estimarSegundosPorLetras(0), 0.0001f)
    }

    @Test
    fun janelaAdaptativaEncolheEmEconomiaDeBateriaEMotoresMuitoRapidos() {
        val economia = PlanoDeAntecipacao.janelaAdaptativa(rtfMedido = 1.2f, modoEconomiaBateria = true)
        assertEquals(1, economia.limiteParagrafos)
        assertEquals(10f, economia.orcamentoS, 0.0001f)

        val rapido = PlanoDeAntecipacao.janelaAdaptativa(rtfMedido = 0.2f, modoEconomiaBateria = false)
        assertEquals(2, rapido.limiteParagrafos)
        assertEquals(12f, rapido.orcamentoS, 0.0001f)

        val moderado = PlanoDeAntecipacao.janelaAdaptativa(rtfMedido = 0.5f, modoEconomiaBateria = false)
        assertEquals(3, moderado.limiteParagrafos)
        assertEquals(18f, moderado.orcamentoS, 0.0001f)

        val lento = PlanoDeAntecipacao.janelaAdaptativa(rtfMedido = 1.1f, modoEconomiaBateria = false)
        assertEquals(PlanoDeAntecipacao.LIMITE_PARAGRAFOS_A_FRENTE, lento.limiteParagrafos)
        assertEquals(PlanoDeAntecipacao.ORCAMENTO_AUDIO_A_FRENTE_S, lento.orcamentoS, 0.0001f)
    }

    @Test
    fun profundidadePrefetchParagrafosRespeitaBateriaERtf() {
        assertEquals(1, PlanoDeAntecipacao.profundidadePrefetchParagrafos("android", null, modoEconomiaBateria = true))
        assertEquals(2, PlanoDeAntecipacao.profundidadePrefetchParagrafos("edge", null, modoEconomiaBateria = true))
        assertEquals(2, PlanoDeAntecipacao.profundidadePrefetchParagrafos("onnx", 0.2f, modoEconomiaBateria = false))
        assertEquals(3, PlanoDeAntecipacao.profundidadePrefetchParagrafos("edge", 0.2f, modoEconomiaBateria = false))
        assertEquals(3, PlanoDeAntecipacao.profundidadePrefetchParagrafos("android", null, modoEconomiaBateria = false))
        assertEquals(6, PlanoDeAntecipacao.profundidadePrefetchParagrafos("edge", 0.9f, modoEconomiaBateria = false))
    }
}
