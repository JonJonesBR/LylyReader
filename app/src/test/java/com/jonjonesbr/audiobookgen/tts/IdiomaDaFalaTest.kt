package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class IdiomaDaFalaTest {
    @Test fun vozAndroidComLocaleNoNomeUsaOLocaleDaVoz() {
        assertEquals("pt", idiomaDaFala("android::com.google::pt-BR-language", "en", "en-US"))
    }

    @Test fun vozAndroidComLocaleForaDePtEnEsViraIngles() {
        assertEquals("en", idiomaDaFala("android::com.x::de-DE-x-local", "pt", "pt-BR"))
    }

    @Test fun vozSemLocaleSegueOLivro() {
        assertEquals("es", idiomaDaFala("elevenlabs-abc123", "es", "pt-BR"))
    }

    @Test fun semIdiomaDoLivroUsaOIdiomaDoAparelho() {
        assertEquals("pt-BR", idiomaDaFala("elevenlabs-abc123", null, "pt-BR"))
        assertEquals("pt-BR", idiomaDaFala("android::com.x::voz-sem-locale", null, "pt-BR"))
    }
}
