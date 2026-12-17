package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecuperacaoSupertonicTest {
    private val texto = "A menina chegou cedo na praça, o menino voltou tarde para casa."
    private val chamadas = mutableListOf<String>()
    private val curto = ByteArray(200)
    private val longo = ByteArray(2_000)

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
        assertEquals(listOf(texto) + TrechosSupertonic.metades(texto)!!, chamadas)
        assertTrue(resultado.dividido)
        assertFalse(resultado.rapido)
        assertEquals(4_008, resultado.audio.size)
    }

    @Test fun metadeComprimidaPreservaSegundaTentativaEReaproveitaPartes() {
        val resultado = verificar(curto, curto, longo, curto)
        assertEquals(4, chamadas.size)
        assertEquals(texto, chamadas.last())
        assertTrue(resultado.rapido)
        assertEquals(2_208, resultado.audio.size)
    }

    @Test fun metadeAusenteNuncaSubstituiFraseInteira() {
        val resultado = verificar(curto, null, longo, curto)
        assertSame(curto, resultado.audio)
        assertFalse(resultado.dividido)
    }

    @Test fun outrasVersoesMantemOrdemAnterior() {
        verificar(curto, curto, longo, longo, v3 = false)
        assertEquals(listOf(texto, texto) + TrechosSupertonic.metades(texto)!!, chamadas)
    }
}
