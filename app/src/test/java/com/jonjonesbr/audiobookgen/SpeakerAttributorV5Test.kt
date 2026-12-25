package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.domain.OfflineSpeakerAttributor
import com.jonjonesbr.audiobookgen.domain.SpeakerAiPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerAttributorV5Test {

    @Test
    fun autoFundeNomeCompletoComSobrenomeSemAmbiguidade() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "“Bom dia”, disse Fitzwilliam Darcy.",
                "“Muito prazer”, respondeu o Sr. Darcy.",
                "“Concordo”, afirmou Darcy."
            )
        )
        assertEquals(1, result.speakers.size)
        assertEquals(3, result.speakers.single().utteranceCount)
        assertEquals(
            List(3) { result.speakers.single().id },
            result.paragraphs.map { it.segments.first().speakerId }
        )
    }

    @Test
    fun naoAutoFundeSobrenomeCompartilhadoPorDoisPersonagens() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "“Bom dia”, disse Elizabeth Bennet.",
                "“Olá”, respondeu Jane Bennet.",
                "“Entrem”, pediu a Sra. Bennet."
            )
        )
        assertEquals(3, result.speakers.size)
    }

    @Test
    fun naoAutoFundeTitulosDeGenerosOpostos() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "“Silêncio”, disse o Sr. Darcy.",
                "“Jamais”, respondeu a Sra. Elizabeth Darcy."
            )
        )
        assertEquals(2, result.speakers.size)
        assertFalse(
            result.paragraphs[0].segments.first().speakerId ==
                result.paragraphs[1].segments.first().speakerId
        )
    }

    @Test
    fun vocativoDirecionaProximaFalaMesmoEmCenaComTresPersonagens() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "— Bom dia — disse Ana.",
                "— Tudo ótimo — respondeu Beto.",
                "— Também estou aqui — comentou Carlos.",
                "— Carlos, o que você acha da proposta? — perguntou Ana.",
                "— Acho excelente."
            )
        )
        assertEquals("character:carlos", result.paragraphs[4].segments.first().speakerId)
    }

    @Test
    fun falaComAspasSemFechamentoContinuaComMesmoPersonagemNoParagrafoSeguinte() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "“Estou pronta”, disse Ana.",
                "“Vamos embora”, disse Beto.",
                "Respirando fundo, Ana disse:",
                "“Preciso contar a verdade desde o começo.",
                "“Foi no inverno passado que tudo mudou.”"
            )
        )
        assertEquals("character:ana", result.paragraphs[3].segments.first().speakerId)
        assertEquals("character:ana", result.paragraphs[4].segments.first().speakerId)
    }

    @Test
    fun memoriaDeCenaMantemPronomeAposNarracaoEZeraEmQuebraDeCena() {
        val result = OfflineSpeakerAttributor.analyze(
            listOf(
                "— Vamos — disse Marina.",
                "A chuva caía forte.",
                "As ruas estavam vazias.",
                "O vento balançava as árvores.",
                "Um trovão ecoou ao longe.",
                "— Que frio — murmurou ela.",
                "* * *",
                "— Quem está aí? — perguntou ela."
            )
        )
        assertEquals("character:marina", result.paragraphs[5].segments.first().speakerId)
        assertEquals("narrator", result.paragraphs[7].segments.first().speakerId)
    }

    @Test
    fun modoHibridoEnviaApenasParagrafosAmbiguosComContextoAoRedor() {
        val livro = listOf(
            "A sala estava em silêncio.",
            "— Bom dia — disse Ana.",
            "— Tudo bem — respondeu Beto.",
            "— E agora?",
            "— Vamos partir — declarou Ana.",
            "— Precisamos correr — disse Carlos.",
            "— Concordo."
        )
        val ambiguos = OfflineSpeakerAttributor.ambiguousDialogueParagraphs(livro)
        assertFalse(1 in ambiguos)
        assertFalse(2 in ambiguos)
        assertTrue(3 in ambiguos)
        assertFalse(4 in ambiguos)
        assertFalse(5 in ambiguos)
        assertTrue(6 in ambiguos)

        val lotes = SpeakerAiPlanner.planBatches(livro, onlyAmbiguous = true)
        val lote = lotes.single()
        assertEquals(listOf(3, 6), lote.classify)
        // Contexto inclui os parágrafos imediatamente anteriores a cada bloco ambíguo.
        assertTrue(1 in lote.context)
        assertTrue(2 in lote.context)
        assertTrue(4 in lote.context)
        assertTrue(5 in lote.context)
    }
}
