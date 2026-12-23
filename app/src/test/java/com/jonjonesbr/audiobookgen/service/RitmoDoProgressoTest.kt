package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertEquals
import org.junit.Test

class RitmoDoProgressoTest {

    @Test
    fun telaAcesaDaIntervaloDe50Ms() {
        val ritmo = RitmoDoProgresso { true }
        assertEquals(50L, ritmo.proximo())
    }

    @Test
    fun telaApagadaDaIntervaloDe500Ms() {
        val ritmo = RitmoDoProgresso { false }
        assertEquals(500L, ritmo.proximo())
    }

    @Test
    fun telaAcesaConsultaOSistemaSoAcadaVintePassos() {
        var consultas = 0
        val ritmo = RitmoDoProgresso {
            consultas++
            true
        }
        repeat(40) { ritmo.proximo() }
        assertEquals(2, consultas)
    }

    @Test
    fun telaApagadaConsultaOSistemaACadaPasso() {
        var consultas = 0
        val ritmo = RitmoDoProgresso {
            consultas++
            false
        }
        repeat(5) { ritmo.proximo() }
        assertEquals(5, consultas)
    }

    @Test
    fun telaQueVoltaAcesaTemOIntervaloDeVolta() {
        var acesa = false
        val ritmo = RitmoDoProgresso { acesa }
        assertEquals(500L, ritmo.proximo())
        acesa = true
        assertEquals(50L, ritmo.proximo())
    }

    @Test
    fun primeiraChamadaJaConsultaATela() {
        var consultas = 0
        val ritmo = RitmoDoProgresso {
            consultas++
            false
        }
        ritmo.proximo()
        assertEquals(1, consultas)
    }
}
