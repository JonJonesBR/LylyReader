package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogoDoElencoTest {
    private val perfil = PerfilVozPersonagem(tomMeiosTons = -2, velocidadePct = 5, agudosDb = 2)
    private val elenco = listOf(
        DetectedSpeaker("ana", "Ana", 2, voiceProfile = perfil),
        DetectedSpeaker("leo", "Leo", 1, voiceId = "voz2")
    )
    private val narrador = SpeakerSegment(OfflineSpeakerAttributor.NARRATOR_ID, "perguntou Ana.")
    private val ana = SpeakerSegment("ana", "— Onde você estava?")
    private val leo = SpeakerSegment("leo", "— Em casa.")

    @Test
    fun prefereTresVozesContiguasNaOrdemDoLivroComMesmoPlanoDaGuiada() {
        val mapa = SpeakerAttributionResult(
            elenco,
            listOf(
                ParagraphSpeakerSegments(0, listOf(narrador, ana)),
                ParagraphSpeakerSegments(1, listOf(ana, narrador)),
                ParagraphSpeakerSegments(2, listOf(leo))
            )
        )
        val falas = dialogoDoElenco(mapa, "base")
        assertEquals(listOf("Ana", null, "Leo"), falas.map { it.personagem })
        assertEquals(mapa.voicePlan(1, "base") + mapa.voicePlan(2, "base"), falas.map { it.segmento })
        assertEquals(perfil, falas.first().segmento.voiceProfile)
    }

    @Test
    fun duasVozesComMesmaBaseETimbresDistintosBastam() {
        val mapa = SpeakerAttributionResult(elenco, listOf(ParagraphSpeakerSegments(0, listOf(ana, narrador))))
        assertEquals(listOf("Ana", null), dialogoDoElenco(mapa, "base").map { it.personagem })
        assertTrue(dialogoDoElenco(mapa.copy(speakers = emptyList()), "base").isEmpty())
    }

    @Test
    fun naoJuntaFalasDistantesNemCortaFrasesParaCaber() {
        val mapa = SpeakerAttributionResult(
            elenco,
            listOf(
                ParagraphSpeakerSegments(0, listOf(ana)),
                ParagraphSpeakerSegments(2, listOf(leo, narrador.copy(text = "a".repeat(LIMITE_DA_PREVIA)), ana))
            )
        )
        assertTrue(dialogoDoElenco(mapa, "base").isEmpty())
    }
}
