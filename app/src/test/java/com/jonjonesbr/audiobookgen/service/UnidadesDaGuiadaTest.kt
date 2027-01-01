package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnidadesDaGuiadaTest {

    @Test
    fun motoresLocaisDeOracoesUsamOPipeline() {
        listOf("kokoro", "onnx", "pocket", "phonon", "moss", "zonos", "pokka", "neutts").forEach {
            assertTrue(it, usaPipelineDeOracoes(it))
        }
    }

    @Test
    fun motoresDeNuvemEAndroidNaoUsamOPipeline() {
        listOf("edge", "gemini", "elevenlabs", "android", "paradee", "").forEach {
            assertFalse(it, usaPipelineDeOracoes(it))
        }
    }

    @Test
    fun contaSoParagrafosComLetraOuNumero() {
        assertEquals(2, unidadesCom("Um.", "...", "Dois.").contarUnidadesParaPreparo(0, 2))
    }

    @Test
    fun contarLimitaOIntervaloAoLivro() {
        assertEquals(2, unidadesCom("Um.", "...", "Dois.").contarUnidadesParaPreparo(-5, 99))
        assertEquals(0, unidadesCom().contarUnidadesParaPreparo(0, 3))
    }

    @Test
    fun unidadesDoCapituloTrazemOIndiceEOTextoComAVozDoNarrador() {
        assertEquals(
            listOf(0 to ("Um." to "voz-a"), 2 to ("Dois." to "voz-a")),
            unidadesCom("Um.", "...", "Dois.").unidadesDoCapitulo(0, 2, "voz-a", "android")
        )
    }

    private fun unidadesCom(vararg textos: String) = UnidadesDaGuiada(
        UnidadesDaGuiada.Callbacks(
            paragrafos = { textos.map { Paragrafo(it, 0, 0) } },
            vozEMotorAtual = { "voz-a" to "android" },
            planoMultiVoz = { _, _ -> null },
            vozUnicaDePersonagem = { _, _ -> null },
            oracoesDoParagrafo = { _, _ -> emptyList() }
        )
    )
}
