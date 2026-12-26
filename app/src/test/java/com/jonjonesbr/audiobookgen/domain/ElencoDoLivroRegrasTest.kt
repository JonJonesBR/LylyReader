package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.util.VoiceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElencoDoLivroRegrasTest {

    @Test
    fun primeiraFalaDoPersonagemPrefereFalaRicaETruncaLongo() {
        val result = SpeakerAttributionResult(
            speakers = listOf(DetectedSpeaker("ana", "Ana", 3)),
            paragraphs = listOf(
                ParagraphSpeakerSegments(0, listOf(SpeakerSegment("ana", "Sim."))),
                ParagraphSpeakerSegments(
                    1,
                    listOf(SpeakerSegment("ana", "\"Não vou embora antes de saber a verdade.\""))
                ),
                ParagraphSpeakerSegments(2, listOf(SpeakerSegment("ana", "Outra fala.")))
            )
        )
        assertEquals(
            "Não vou embora antes de saber a verdade.",
            primeiraFalaDoPersonagem(result, "ana")
        )
        assertEquals(
            "Não vou embora…",
            primeiraFalaDoPersonagem(result, "ana", limiteChars = 15)
        )
        assertNull(primeiraFalaDoPersonagem(result, "inexistente"))
    }

    @Test
    fun primeiraFalaCaiNaCurtaQuandoTodasSaoCurtas() {
        val result = SpeakerAttributionResult(
            speakers = listOf(DetectedSpeaker("beto", "Beto", 1)),
            paragraphs = listOf(
                ParagraphSpeakerSegments(0, listOf(SpeakerSegment("beto", "Sim.")))
            )
        )
        assertEquals("Sim.", primeiraFalaDoPersonagem(result, "beto"))
    }

    @Test
    fun detectaMultiplosMotoresNoElenco() {
        val mesmoMotor = SpeakerAttributionResult(
            speakers = listOf(
                DetectedSpeaker("ana", "Ana", 5, voiceId = "phonon-f2-pt"),
                DetectedSpeaker("beto", "Beto", 4, voiceId = "phonon-m1-pt")
            ),
            paragraphs = emptyList()
        )
        val misto = mesmoMotor.copy(
            speakers = listOf(
                DetectedSpeaker("ana", "Ana", 5, voiceId = "phonon-f2-pt"),
                DetectedSpeaker("beto", "Beto", 4, voiceId = "supertonic-m1-pt")
            )
        )
        val resolver: (String, String) -> String = { voz, fallback ->
            when {
                voz.startsWith("phonon-") -> "phonon"
                voz.startsWith("supertonic-") -> "onnx"
                else -> fallback
            }
        }
        assertFalse(elencoUsaMultiplosMotores(mesmoMotor, "phonon-f1-pt", "phonon", resolver))
        assertTrue(elencoUsaMultiplosMotores(misto, "phonon-f1-pt", "phonon", resolver))
    }

    @Test
    fun sugerirElencoAutomaticoPriorizaMesmoMotorDoNarrador() {
        val speakers = listOf(
            DetectedSpeaker("ana", "Ana", 10),
            DetectedSpeaker("beto", "Beto", 8)
        )
        val genders = mapOf("ana" to SpeakerGender.FEMALE, "beto" to SpeakerGender.MALE)
        val candidatas = listOf(
            VoiceOption("supertonic-f1-pt", "Super F1", "pt-BR", isMale = false, engine = "onnx", description = ""),
            VoiceOption("supertonic-m1-pt", "Super M1", "pt-BR", isMale = true, engine = "onnx", description = ""),
            VoiceOption("phonon-f2-pt", "Phonon F2", "pt-BR", isMale = false, engine = "phonon", description = ""),
            VoiceOption("phonon-m1-pt", "Phonon M1", "pt-BR", isMale = true, engine = "phonon", description = "")
        )
        val sugeridas = sugerirElencoAutomatico(
            speakers = speakers,
            genders = genders,
            candidates = candidatas,
            narratorVoiceId = "phonon-f1-pt",
            narratorLanguage = "pt-BR",
            narratorEngine = "phonon",
            isReady = { true }
        )
        assertEquals("phonon-f2-pt", sugeridas["ana"])
        assertEquals("phonon-m1-pt", sugeridas["beto"])
    }
}
