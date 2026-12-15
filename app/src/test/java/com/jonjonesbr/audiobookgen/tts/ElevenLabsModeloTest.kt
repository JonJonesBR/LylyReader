package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevenLabsModeloTest {

    @Test fun `usa o v3 e guarda o cache com o nome dele`() {
        assertEquals("eleven_v3", ElevenLabsTtsEngine.MODEL_ID)
        assertEquals("elevenlabs-eleven_v3", TtsChunkCache.revisaoModelo("elevenlabs-abc123"))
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
