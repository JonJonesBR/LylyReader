package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCatalogMotorCompatibilidadeTest {

    @Test fun vozCompativelComMotorTrocaVozDeOutroMotorEMantemDoMesmo() {
        assertEquals("pt-BR-AntonioNeural", VoiceCatalog.vozCompativelComMotor("pt-BR-AntonioNeural", "edge"))
        assertEquals(
            VoiceCatalog.defaultFor("gemini").id,
            VoiceCatalog.vozCompativelComMotor("pt-BR-AntonioNeural", "gemini"),
        )
        assertEquals(
            VoiceCatalog.defaultFor("edge").id,
            VoiceCatalog.vozCompativelComMotor("Kore", "edge"),
        )
        assertEquals(
            VoiceCatalog.defaultFor("phonon").id,
            VoiceCatalog.vozCompativelComMotor("kokoro-pf-dora", "phonon"),
        )
        assertEquals("openai-minha-voz", VoiceCatalog.vozCompativelComMotor("openai-minha-voz", "openai"))
        assertEquals("byom-mms-por", VoiceCatalog.vozCompativelComMotor("byom-mms-por", "kokoro"))
        assertEquals(
            VoiceCatalog.defaultFor("edge").id,
            VoiceCatalog.vozCompativelComMotor("byom-mms-por", "edge"),
        )
        assertEquals(null, VoiceCatalog.vozCompativelComMotor("kokoro-pf-dora", "android"))
        assertEquals(
            "android::com.google.android.tts::pt-BR-1",
            VoiceCatalog.vozCompativelComMotor("android::com.google.android.tts::pt-BR-1", "android"),
        )
    }
}
