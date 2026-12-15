package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevenLabsModeloTest {

    @Test fun `ritmo normal usa o v3 e outro ritmo usa o v2, que respeita a velocidade`() {
        assertEquals("eleven_v3", ElevenLabsTtsEngine.modeloPara(100))
        assertEquals("eleven_multilingual_v2", ElevenLabsTtsEngine.modeloPara(115))
        assertEquals("eleven_multilingual_v2", ElevenLabsTtsEngine.modeloPara(85))
    }

    @Test fun `cache leva o nome do modelo que gera a fala`() {
        val voz = "elevenlabs-abc123"
        assertEquals("elevenlabs-eleven_v3", TtsChunkCache.revisaoComModeloElevenLabs("x", voz, 100))
        assertEquals("elevenlabs-eleven_multilingual_v2", TtsChunkCache.revisaoComModeloElevenLabs("x", voz, 120))
        // O cache antigo, todo do v2, continua com o mesmo nome.
        assertEquals("elevenlabs-eleven_multilingual_v2", TtsChunkCache.revisaoModelo(voz))
        assertEquals("x", TtsChunkCache.revisaoComModeloElevenLabs("x", "pocket-ptbr-rafael", 100))
    }

    @Test fun `velocidade fica no intervalo da ElevenLabs`() {
        assertEquals(1f, ElevenLabsTtsEngine.velocidade(100), 1e-4f)
        assertEquals(0.7f, ElevenLabsTtsEngine.velocidade(50), 1e-4f)
        assertEquals(1.2f, ElevenLabsTtsEngine.velocidade(200), 1e-4f)
    }

    @Test fun `recusa do modelo tenta o multilingual v2`() {
        assertTrue(ElevenLabsTtsEngine.deveTentarReserva(400))
        assertTrue(ElevenLabsTtsEngine.deveTentarReserva(404))
        assertTrue(ElevenLabsTtsEngine.deveTentarReserva(422))
    }

    @Test fun `chave recusada ou limite nao trocam de modelo`() {
        assertFalse(ElevenLabsTtsEngine.deveTentarReserva(401))
        assertFalse(ElevenLabsTtsEngine.deveTentarReserva(403))
        assertFalse(ElevenLabsTtsEngine.deveTentarReserva(429))
        assertFalse(ElevenLabsTtsEngine.deveTentarReserva(500))
    }
}
