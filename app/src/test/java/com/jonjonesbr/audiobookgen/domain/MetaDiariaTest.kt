package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.data.StatsStore.DiaStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaDiariaTest {
    @Test
    fun aceitaDeUmMinutoAUmDiaInteiro() {
        assertNull(MetaDiaria.deMinutos(-1))
        assertNull(MetaDiaria.deMinutos(0))
        assertEquals(1, MetaDiaria.deMinutos(1)?.minutos)
        assertEquals(1440, MetaDiaria.deMinutos(1440)?.minutos)
        assertNull(MetaDiaria.deMinutos(1441))
    }

    @Test
    fun somaLeituraEEscutaSemDescontarExcessoDeOutroDia() {
        val meta = requireNotNull(MetaDiaria.deMinutos(20))
        val dias = listOf(
            DiaStats("2026-12-30", 0, 25),
            DiaStats("2026-12-31", 11, 9),
            DiaStats("2027-01-01", 19, 0),
            DiaStats("2027-01-02", 0, 0)
        )
        assertEquals(listOf(0, 0, 1, 20), dias.map(meta::restantes))
        assertEquals(2, dias.count(meta::atingida))
        assertFalse(meta.atingida(dias.last()))
        assertTrue(meta.atingida(dias.first()))
    }
}
