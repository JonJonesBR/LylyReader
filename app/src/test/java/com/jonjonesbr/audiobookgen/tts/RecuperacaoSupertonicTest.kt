package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RecuperacaoSupertonicTest {
    private val partes = listOf("A menina chegou cedo na praça central,", "o menino voltou tarde para a casa azul.")
    private val texto = partes.joinToString(" ")
    private val chamadas = mutableListOf<String>()
    private val curto = ByteArray(200)
    private val longo = ByteArray(3_000)

    private fun verificar(vararg respostas: ByteArray?, v3: Boolean = true): FalaVerificada {
        val motor = RecuperacaoSupertonic(100, 4, 10f, v3) { parte, _ ->
            chamadas += parte
            respostas[chamadas.lastIndex]
        }
        return motor.verificar(texto, curto, 1f)
    }

    @Test fun aceitaOriginalSemChamarMotor() {
        val motor = RecuperacaoSupertonic(100, 4, 10f, true) { _, _ -> error("síntese indevida") }
        assertSame(longo, motor.verificar(texto, longo, 1f).audio)
    }

    @Test fun primeiraCorrecaoBoaDispensaDivisao() {
        assertSame(longo, verificar(longo).audio)
        assertEquals(listOf(texto), chamadas)
    }

    @Test fun duasMetadesValidasPoupamSegundaFraseInteira() {
        val resultado = verificar(curto, longo, longo)
        assertEquals(listOf(texto) + partes, chamadas)
        assertTrue(resultado.dividido)
        assertFalse(resultado.rapido)
        assertEquals(6_008, resultado.audio.size)
    }

    @Test fun metadesNaoHerdamDesaceleracaoDaFraseInteira() {
        val motor = RecuperacaoSupertonic(100, 4, 10f, true) { parte, velocidade ->
            if (parte == texto) {
                curto
            } else {
                assertEquals(1.2f, velocidade, 0f)
                longo
            }
        }
        val resultado = motor.verificar(texto, curto, 1.2f)
        assertTrue(resultado.dividido)
        assertEquals(1.2f, resultado.velocidade, 0f)
    }

    @Test fun falhaDaSegundaCorrecaoNaoRepeteAsMetades() {
        val resultado = verificar(curto, curto, longo, null)
        assertEquals(listOf(texto) + partes + texto, chamadas)
        assertTrue(resultado.dividido)
    }

    @Test fun metadeComprimidaPreservaSegundaTentativaEReaproveitaPartes() {
        val resultado = verificar(curto, curto, longo, curto)
        assertEquals(4, chamadas.size)
        assertEquals(texto, chamadas.last())
        assertTrue(resultado.rapido)
        assertEquals(3_208, resultado.audio.size)
    }

    @Test fun metadeAusenteNuncaSubstituiFraseInteira() {
        val resultado = verificar(curto, null, longo, curto)
        assertSame(curto, resultado.audio)
        assertFalse(resultado.dividido)
    }

    @Test fun semCortePossivelMantemFraseInteira() {
        val indivisivel = "a".repeat(60)
        val motor = RecuperacaoSupertonic(100, 4, 10f, true) { parte, _ ->
            chamadas += parte
            curto
        }
        assertSame(curto, motor.verificar(indivisivel, curto, 1f).audio)
        assertEquals(listOf(indivisivel, indivisivel), chamadas)
    }

    @Test fun duracaoInversamenteProporcionalAVelocidadeBastaUmaCorrecao() {
        val frase = texto.replace(",", "")
        for (pedida in listOf(0.8f, 1f, 1.5f)) {
            fun pcm(velocidade: Float) = ByteArray(2 * (4_000 / velocidade).toInt())
            val motor = RecuperacaoSupertonic(1_000, 40, 10f, true) { parte, v ->
                assertEquals(frase, parte)
                pcm(v)
            }
            val fala = motor.verificar(frase, pcm(pedida), pedida)
            assertEquals(1, fala.tentativas)
            assertFalse(fala.dividido)
            assertFalse(fala.rapido)
            assertEquals(TrechosSupertonic.letras(frase) / (10f * pedida), fala.audio.segundosPcm16(1_000), 0.002f)
        }
    }

    @Test fun segundaCorrecaoParteDaVelocidadeJaReduzida() {
        val frase = "a".repeat(60)
        val motor = RecuperacaoSupertonic(1_000, 40, 10f, true) { _, v ->
            ByteArray(2 * (2_400 / v).toInt())
        }
        val fala = motor.verificar(frase, ByteArray(4_800), 1f)
        assertEquals(2, fala.tentativas)
        assertEquals(0.4f, fala.velocidade, 0.001f)
        assertFalse(fala.rapido)
    }

    @Test fun semVirgulaTentaFraseInteiraAntesDeCortar() {
        val frase = texto.replace(",", "")
        val completa = ByteArray(6_000)
        val motor = RecuperacaoSupertonic(100, 4, 10f, true) { parte, _ ->
            chamadas += parte
            if (chamadas.size == 1) curto else completa
        }
        assertSame(completa, motor.verificar(frase, curto, 1f).audio)
        assertEquals(listOf(frase, frase), chamadas)
    }

    @Test fun corteInevitavelSemVirgulaNaoAcrescentaSilencio() {
        val frase = texto.replace(",", "")
        val motor = RecuperacaoSupertonic(100, 4, 10f, true) { parte, _ ->
            chamadas += parte
            if (parte == frase) curto else longo
        }
        val resultado = motor.verificar(frase, curto, 1f)
        assertEquals(listOf(frase, frase) + partes, chamadas)
        assertTrue(resultado.dividido)
        assertEquals(2 * longo.size, resultado.audio.size)
    }

    /** PCM16 a 1 kHz (1 amostra por ms): silêncio, tom e silêncio, com a mesma borda de cada lado. */
    private fun falaComBordas(duracaoMs: Int, falaMs: Int): ByteArray {
        val bordaMs = (duracaoMs - falaMs) / 2
        val buffer = ByteBuffer.allocate(2 * duracaoMs).order(ByteOrder.LITTLE_ENDIAN)
        repeat(duracaoMs) { i ->
            val amostra = if (i in bordaMs until bordaMs + falaMs) 8_000 else 0
            buffer.putShort(amostra.toShort())
        }
        return buffer.array()
    }

    @Test fun falaNormalComBordasLongasNaoEhRefeita() {
        // 86 letras em 9,59 s com 1,40 s de bordas: o bruto pede refazer, mas a fala está no ritmo típico líquido
        val texto = "a".repeat(86)
        val natural = falaComBordas(9_590, 8_190)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, true, 9.67f) { _, _ -> error("síntese indevida") }
        assertSame(natural, motor.verificar(texto, natural, 1f).audio)
    }

    @Test fun falaComprimidaComBordasLongasAindaEhRefeita() {
        // Mesmo texto em 7,5 s: a fala sai a 14,1 letras/s, acima do típico líquido
        val texto = "a".repeat(86)
        val comprimida = falaComBordas(7_500, 6_100)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, true, 9.67f) { parte, _ ->
            chamadas += parte
            null
        }
        motor.verificar(texto, comprimida, 1f)
        assertEquals(texto, chamadas.first())
    }

    @Test fun semTipicoLiquidoFalaNormalAindaEhRefeita() {
        val texto = "a".repeat(86)
        val natural = falaComBordas(9_590, 8_190)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, true) { parte, _ ->
            chamadas += parte
            null
        }
        motor.verificar(texto, natural, 1f)
        assertEquals(texto, chamadas.first())
    }

    @Test fun audioMudoAindaEhRefeito() {
        val texto = "a".repeat(86)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, true, 9.67f) { parte, _ ->
            chamadas += parte
            null
        }
        motor.verificar(texto, ByteArray(2 * 9_590), 1f)
        assertEquals(texto, chamadas.first())
    }

    @Test fun outrasVersoesTambemUsamORitmoDaFala() {
        val texto = "a".repeat(86)
        val natural = falaComBordas(9_590, 8_190)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, false, 9.67f) { parte, _ ->
            chamadas += parte
            null
        }
        assertSame(natural, motor.verificar(texto, natural, 1f).audio)
        assertTrue(chamadas.isEmpty())
        motor.verificar(texto, falaComBordas(7_500, 6_100), 1f)
        assertEquals(texto, chamadas.first())
    }

    @Test fun metadesComFalaNormalSaoAceitas() {
        // 31 letras em 3,5 s: o bruto (8,9) passa do limite, mas a fala (10,0) está no ritmo típico líquido
        val comprimida = falaComBordas(5_500, 4_100)
        val metade = falaComBordas(3_500, 3_100)
        val motor = RecuperacaoSupertonic(1_000, 4, 7.4f, true, 9.67f) { parte, _ ->
            chamadas += parte
            if (parte == texto) comprimida else metade
        }
        val resultado = motor.verificar(texto, comprimida, 1f)
        assertEquals(listOf(texto) + partes, chamadas)
        assertTrue(resultado.dividido)
        assertFalse(resultado.rapido)
    }

    @Test fun outrasVersoesMantemOrdemAnterior() {
        verificar(curto, curto, longo, longo, v3 = false)
        assertEquals(listOf(texto, texto) + partes, chamadas)
    }
}
