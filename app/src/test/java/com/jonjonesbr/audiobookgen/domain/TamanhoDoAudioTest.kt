package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class TamanhoDoAudioTest {
    @Test fun arredondaParaCimaPorFormato() {
        assertEquals(22L, tamanhoEstimadoMb(1.hours, "edge"))
        assertEquals(29L, tamanhoEstimadoMb(1.hours, "onnx"))
        assertEquals(58L, tamanhoEstimadoMb(1.hours, "gemini"))
        assertEquals(58L, tamanhoEstimadoMb(1.hours, "openrouter"))
        assertEquals(58L, tamanhoEstimadoMb(1.hours, "elevenlabs"))
        assertEquals(1L, tamanhoEstimadoMb(2.seconds, "piper"))
    }
}
