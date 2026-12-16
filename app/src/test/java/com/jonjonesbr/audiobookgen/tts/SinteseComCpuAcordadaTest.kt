package com.jonjonesbr.audiobookgen.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A CPU fica acordada durante a síntese e a trava é solta em qualquer saída (sucesso, falha ou cancelamento). */
class SinteseComCpuAcordadaTest {

    private val eventos = mutableListOf<String>()

    private fun embrulhar(
        interno: TtsSynthesizer,
        segurar: () -> Unit = { eventos += "segurou" }
    ) = SinteseComCpuAcordada(interno, segurar) { eventos += "soltou" }

    private fun sintetizador(
        erro: String? = null,
        acao: suspend (String) -> String? = { "/cache/$it.wav" }
    ) = object : TtsSynthesizer {
        override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
            eventos += "sintetizou"
            return acao(texto)
        }

        override fun ultimoErro(): String? = erro
    }

    @Test
    fun seguraAntesESoltaDepoisDaSintese() = runBlocking {
        val caminho = embrulhar(sintetizador()).synthesize("frase", "voz", 100)

        assertEquals("/cache/frase.wav", caminho)
        assertEquals(listOf("segurou", "sintetizou", "soltou"), eventos)
    }

    @Test
    fun soltaQuandoASinteseFalhaSemCaminho() = runBlocking {
        val caminho = embrulhar(sintetizador(erro = "falhou") { null }).synthesize("frase", "voz", 100)

        assertEquals(null, caminho)
        assertEquals(listOf("segurou", "sintetizou", "soltou"), eventos)
    }

    @Test
    fun soltaQuandoASinteseECancelada() {
        val embrulhado = embrulhar(sintetizador { throw CancellationException("parou") })
        try {
            runBlocking { embrulhado.synthesize("frase", "voz", 100) }
            fail("o cancelamento devia passar adiante")
        } catch (esperado: CancellationException) {
            assertTrue(esperado.message == "parou")
        }
        assertEquals(listOf("segurou", "sintetizou", "soltou"), eventos)
    }

    @Test
    fun trancaNegadaSintetizaMesmoAssimENaoSoltaOQueNaoSegurou() = runBlocking {
        val embrulhado = embrulhar(sintetizador(), segurar = { throw SecurityException("sem permissão") })

        val caminho = embrulhado.synthesize("frase", "voz", 100)

        assertEquals("/cache/frase.wav", caminho)
        assertEquals(listOf("sintetizou"), eventos)
    }

    @Test
    fun repassaOUltimoErroDoSintetizadorInterno() {
        assertEquals("falhou", embrulhar(sintetizador(erro = "falhou")).ultimoErro())
    }
}
