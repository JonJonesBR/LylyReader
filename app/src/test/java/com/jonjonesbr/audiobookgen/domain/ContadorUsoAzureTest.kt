package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ContadorUsoAzureTest {

    @Test
    fun `chaveMes formata ano e mes com zero a esquerda`() {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc).apply {
            set(2026, Calendar.APRIL, 15, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-04", ContadorUsoAzure.chaveMes(cal.timeInMillis, utc))
    }

    @Test
    fun `somar acumula no mesmo mes e ignora valores nao positivos`() {
        val (mes1, total1) = ContadorUsoAzure.somar("2026-04", 12_000L, 3_500, "2026-04")
        assertEquals("2026-04", mes1)
        assertEquals(15_500L, total1)

        val (_, total2) = ContadorUsoAzure.somar("2026-04", total1, -50, "2026-04")
        assertEquals(15_500L, total2)
    }

    @Test
    fun `somar e resumo reiniciam automaticamente na virada de mes`() {
        val (mesNovo, totalNovo) = ContadorUsoAzure.somar("2026-03", 490_000L, 250, "2026-04")
        assertEquals("2026-04", mesNovo)
        assertEquals(250L, totalNovo)

        val resumo = ContadorUsoAzure.resumo("2026-03", 490_000L, "2026-04")
        assertEquals("2026-04", resumo.mes)
        assertEquals(0L, resumo.caracteres)
        assertEquals(0, resumo.percentual)
        assertEquals(NivelUsoAzure.NORMAL, resumo.nivel)
    }

    @Test
    fun `resumo classifica faixas normal, proximo do limite e limite atingido`() {
        val normal = ContadorUsoAzure.resumo("2026-04", 399_999L, "2026-04")
        assertEquals(79, normal.percentual)
        assertEquals(NivelUsoAzure.NORMAL, normal.nivel)

        val proximo = ContadorUsoAzure.resumo("2026-04", 400_000L, "2026-04")
        assertEquals(80, proximo.percentual)
        assertEquals(NivelUsoAzure.PROXIMO_LIMITE, proximo.nivel)

        val atingido = ContadorUsoAzure.resumo("2026-04", 525_000L, "2026-04")
        assertEquals(105, atingido.percentual)
        assertEquals(NivelUsoAzure.LIMITE_ATINGIDO, atingido.nivel)
    }
}
