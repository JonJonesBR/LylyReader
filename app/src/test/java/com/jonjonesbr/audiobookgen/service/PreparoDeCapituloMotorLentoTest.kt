package com.jonjonesbr.audiobookgen.service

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
}
