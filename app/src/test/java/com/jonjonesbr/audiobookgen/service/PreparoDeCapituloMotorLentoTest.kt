package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparoDeCapituloMotorLentoTest {
    @Test fun kokoroEZonosSaoLentos() {
        assertTrue(PreparoDeCapitulo.motorLentoNoPreparo("kokoro", "kokoro-pt"))
        assertTrue(PreparoDeCapitulo.motorLentoNoPreparo("zonos", "zonos3-pt-leonor"))
    }

    @Test fun pokka421MEhLentoEMiniNao() {
        assertTrue(PreparoDeCapitulo.motorLentoNoPreparo("pokka", "pokka-421m-pt-alice"))
        assertFalse(PreparoDeCapitulo.motorLentoNoPreparo("pokka", "pokka-mini-pt-alice"))
    }

    @Test fun outrosMotoresNaoSaoLentos() {
        assertFalse(PreparoDeCapitulo.motorLentoNoPreparo("pocket", "pocket-ptbr-rafael"))
        assertFalse(PreparoDeCapitulo.motorLentoNoPreparo("moss", "moss-ptbr-1"))
    }

    @Test fun concorrenciaNoPreparoAceleraApenasMotoresOnlineSeguros() {
        assertEquals(2, PreparoDeCapitulo.concorrenciaNoPreparo("edge"))
        assertEquals(3, PreparoDeCapitulo.concorrenciaNoPreparo("azure"))
        assertEquals(2, PreparoDeCapitulo.concorrenciaNoPreparo("openai"))
        assertEquals(1, PreparoDeCapitulo.concorrenciaNoPreparo("gemini"))
        assertEquals(1, PreparoDeCapitulo.concorrenciaNoPreparo("elevenlabs"))
        assertEquals(1, PreparoDeCapitulo.concorrenciaNoPreparo("kokoro"))
    }
}
