package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class NeuTtsCustomVoicesTest {
    @Test fun isCustomValidaPrefixoEUuid() {
        val idValido = NeuTtsCustomVoices.PREFIX + UUID.randomUUID().toString()
        assertTrue(NeuTtsCustomVoices.isCustom(idValido))
        assertFalse(NeuTtsCustomVoices.isCustom("neutts-ptbr-sofia"))
        assertFalse(NeuTtsCustomVoices.isCustom("neutts-clone-nao-e-uuid"))
    }

    @Test fun wav24kParaFloatsConverteELimitaAVinteSegundos() {
        val amostras4s = NeuTtsCustomVoices.SAMPLE_RATE * 4
        val floats = NeuTtsCustomVoices.wav24kParaFloats(criarWavPcm16Mono(amostras4s, NeuTtsCustomVoices.SAMPLE_RATE))
        assertEquals(amostras4s, floats.size)
        assertEquals(0.5f, floats[0], 0.001f)

        val amostras25s = NeuTtsCustomVoices.SAMPLE_RATE * 25
        val truncado = NeuTtsCustomVoices.wav24kParaFloats(
            criarWavPcm16Mono(amostras25s, NeuTtsCustomVoices.SAMPLE_RATE)
        )
        assertEquals(NeuTtsCustomVoices.MAX_SECONDS * NeuTtsCustomVoices.SAMPLE_RATE, truncado.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wav24kParaFloatsRejeitaAudioCurtoDemais() {
        val amostras2s = NeuTtsCustomVoices.SAMPLE_RATE * 2
        NeuTtsCustomVoices.wav24kParaFloats(criarWavPcm16Mono(amostras2s, NeuTtsCustomVoices.SAMPLE_RATE))
    }

    @Test fun descreverAvisosTraduzBitsConhecidos() {
        assertTrue(NeuTtsCustomVoices.descreverAvisos(0).isEmpty())
        val avisos = NeuTtsCustomVoices.descreverAvisos(
            NeuTtsCustomVoices.WARN_TRANSCRIPT or NeuTtsCustomVoices.WARN_NOISY
        )
        assertEquals(2, avisos.size)
    }

    private fun criarWavPcm16Mono(amostras: Int, sampleRate: Int): ByteArray {
        val dataBytes = amostras * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(1)
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        repeat(amostras) { buf.putShort(16_384) }
        return buf.array()
    }
}
