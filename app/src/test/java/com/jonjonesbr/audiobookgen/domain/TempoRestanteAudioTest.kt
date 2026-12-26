package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TempoRestanteAudioTest {
    private val tocando = PlayerState(
        isPlaying = true,
        currentPosition = 30_000,
        duration = 120_000,
        temCapitulos = true,
        capitulos = listOf(CapituloAudio("A", 0, 60_000), CapituloAudio("B", 60_000, 120_000))
    )

    @Test
    fun velocidadeAjustaCapituloEAudioInclusiveEmPausa() {
        assertEquals(TempoRestanteAudio(90_000, 30_000), tempoRestanteAudio(tocando))
        assertEquals(TempoRestanteAudio(45_000, 15_000), tempoRestanteAudio(tocando.copy(speed = 2f)))
        val pausado = tocando.copy(isPlaying = false, speed = 0.75f)
        assertEquals(TempoRestanteAudio(120_000, 40_000), tempoRestanteAudio(pausado))
    }

    @Test
    fun aoAvancarParaMarcaExataJaContaOProximoCapitulo() {
        val naMarca = tocando.copy(currentPosition = 60_000, speed = 1.5f)
        assertEquals(TempoRestanteAudio(40_000, 40_000), tempoRestanteAudio(naMarca))
        assertEquals(TempoRestanteAudio(40_001, 1), tempoRestanteAudio(naMarca.copy(currentPosition = 59_999)))
    }

    @Test
    fun omiteCapituloForaDasMarcasELimitaAoFimDoArquivo() {
        val intervalo = tocando.copy(
            capitulos = listOf(CapituloAudio("A", 0, 20_000), CapituloAudio("B", 40_000, 150_000))
        )
        assertEquals(TempoRestanteAudio(90_000, null), tempoRestanteAudio(intervalo))
        val ultimo = intervalo.copy(currentPosition = 100_000)
        assertEquals(TempoRestanteAudio(20_000, 20_000), tempoRestanteAudio(ultimo))
    }

    @Test
    fun evitaPrevisaoInvalidaOuDeAudioEncerrado() {
        assertNull(tempoRestanteAudio(tocando.copy(erroMensagem = "erro")))
        assertNull(tempoRestanteAudio(tocando.copy(duration = Int.MAX_VALUE)))
        assertNull(tempoRestanteAudio(tocando.copy(duration = 0)))
        assertNull(tempoRestanteAudio(tocando.copy(currentPosition = -1)))
        assertNull(tempoRestanteAudio(tocando.copy(currentPosition = tocando.duration)))
        assertNull(tempoRestanteAudio(tocando.copy(currentPosition = 0, isPlaying = false)))
        assertNull(tempoRestanteAudio(tocando.copy(speed = 0f)))
        assertNull(tempoRestanteAudio(tocando.copy(speed = Float.NaN)))
    }
}
