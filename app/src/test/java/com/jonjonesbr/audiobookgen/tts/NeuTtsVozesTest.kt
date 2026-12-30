package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeuTtsVozesTest {
    @Test fun catalogoExpoeSeisVozesEmTresIdiomas() {
        val vozes = NeuTtsVozes.todas
        assertEquals(6, vozes.size)
        assertEquals(setOf("pt", "en", "es"), vozes.map { it.idioma }.toSet())
        assertTrue(vozes.all { it.voiceId.startsWith(NeuTtsVozes.PREFIXO) })
        assertTrue(vozes.all { it.sha256.length == 64 })
        assertTrue(vozes.all { it.transcript.isNotBlank() })
        assertTrue(vozes.all { it.urlMtv.endsWith("/${it.arquivoMtv}") })
    }

    @Test fun reconheceVozFixaEClonadaNoVoiceCatalog() {
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-sofia"))
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-rafael"))
        assertNull(NeuTtsVozes.spec("neutts-inexistente"))
        assertTrue(NeuTtsVozes.ehNeuTts("neutts-ptbr-sofia"))
        assertTrue(NeuTtsVozes.ehNeuTts("neutts-clone-123"))
        assertFalse(NeuTtsVozes.ehNeuTts("phonon-ptbr-debora"))
        assertEquals("neutts", VoiceCatalog.effectiveEngine("neutts-ptbr-sofia", "edge"))
        assertEquals("neutts", VoiceCatalog.effectiveEngine("neutts-clone-abc", "edge"))
        assertEquals(NeuTtsVozes.PACOTE_ID, VoiceCatalog.modelRootId("neutts-ptbr-rafael"))
    }

    @Test fun idiomaCurtoDeTagMapeiaPtEnEs() {
        assertEquals("pt", NeuTtsVozes.idiomaCurtoDeTag("pt-BR"))
        assertEquals("en", NeuTtsVozes.idiomaCurtoDeTag("en-US"))
        assertEquals("es", NeuTtsVozes.idiomaCurtoDeTag("es-ES"))
        assertEquals("pt", NeuTtsVozes.idiomaCurtoDeTag("fr-FR"))
    }
}
