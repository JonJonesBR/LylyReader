package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RitmoMedidoMotorTest {

    @get:Rule
    val pasta = TemporaryFolder()

    @Test
    fun semAmostrasReaisNaoExibeRitmo() {
        val vazia = EstimativaDeGeracao(emptyMap())
        assertFalse(vazia.temMedicoesLocaisReais())
        assertNull(vazia.ritmoMedido("supertonic-f1"))

        val semAmostra = EstimativaDeGeracao(mapOf("onnx" to MedicaoMotor(40.0, amostras = 0)))
        assertFalse(semAmostra.temMedicoesLocaisReais())
        assertNull(semAmostra.ritmoMedido("supertonic-f1"))

        val soNuvem = EstimativaDeGeracao(mapOf("edge" to MedicaoMotor(1.5, amostras = 5)))
        assertFalse(soNuvem.temMedicoesLocaisReais())
        assertNull(soNuvem.ritmoMedido("pt-BR-FranciscaNeural"))
    }

    @Test
    fun classificaFaixasDeRitmoParaMotoresLocais() {
        val estimativa = EstimativaDeGeracao(
            mapOf(
                "onnx" to MedicaoMotor(45.0, amostras = 2),
                "piper" to MedicaoMotor(EstimativaDeGeracao.MS_POR_CHAR_TEMPO_REAL, amostras = 1),
                "moss" to MedicaoMotor(95.0, amostras = 3),
                "pocket" to MedicaoMotor(EstimativaDeGeracao.MS_POR_CHAR_MODERADO, amostras = 1),
                "kokoro" to MedicaoMotor(180.0, amostras = 4),
                "android" to MedicaoMotor(18.0, amostras = 2)
            )
        )

        assertTrue(estimativa.temMedicoesLocaisReais())
        assertEquals(RitmoMedidoMotor.TEMPO_REAL, estimativa.ritmoMedido("supertonic-f1"))
        assertEquals(RitmoMedidoMotor.TEMPO_REAL, estimativa.ritmoMedido("piper-ptbr-faber::main-pt"))
        assertEquals(RitmoMedidoMotor.MODERADO, estimativa.ritmoMedido("moss-ptbr-camila"))
        assertEquals(RitmoMedidoMotor.MODERADO, estimativa.ritmoMedido("pocket-ptbr-rafael"))
        assertEquals(RitmoMedidoMotor.LENTO, estimativa.ritmoMedido("mms-por::main-pt"))
        assertEquals(RitmoMedidoMotor.TEMPO_REAL, estimativa.ritmoMedido("android::com.google.tts::pt-br"))
        assertNull(estimativa.ritmoMedido("phonon-ptbr-f1"))
        assertNull(estimativa.ritmoMedido("Aoede", ehGemini = true))
        assertNull(estimativa.ritmoMedido("openai-alloy"))
        assertNull(estimativa.ritmoMedido("azure-pt-BR-FranciscaNeural"))
    }

    @Test
    fun lerDoArquivoRespeitaAmostrasNaClassificacao() {
        val arquivo = File(pasta.root, EstimativaDeGeracao.ARQUIVO)
        arquivo.writeText(
            """
            {
              "onnx": {"ms_por_char": 38.5, "amostras": 3},
              "piper": {"ms_por_char": 22.0, "amostras": 0},
              "moss": {"ms_por_char": 145.0, "amostras": 1}
            }
            """.trimIndent()
        )
        val lida = EstimativaDeGeracao.lerDoArquivo(arquivo)
        assertTrue(lida.temMedicoesLocaisReais())
        assertEquals(RitmoMedidoMotor.TEMPO_REAL, lida.ritmoMedido("supertonic-m1"))
        assertNull(lida.ritmoMedido("piper-ptbr-cadu::main-pt"))
        assertEquals(RitmoMedidoMotor.LENTO, lida.ritmoMedido("moss-ptbr-lucas"))
    }
}
