package com.jonjonesbr.audiobookgen.domain

import android.os.Build
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliticaTermicaConversaoTest {

    @Test
    fun aparelhoFrioSemEconomiaNaoInserePausa() {
        val res = PoliticaTermicaConversao.calcularDescanso(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            statusTermico = PowerManager.THERMAL_STATUS_NONE,
            modoEconomiaBateria = false
        )
        assertEquals(0, res.pausaEntreBlocosMs)
        assertFalse(res.reduzirCarga)
    }

    @Test
    fun economiaDeBateriaInserePausaCurtaMesmoEmApiMenorQue29() {
        val res = PoliticaTermicaConversao.calcularDescanso(
            sdkInt = Build.VERSION_CODES.O,
            statusTermico = PowerManager.THERMAL_STATUS_SEVERE,
            modoEconomiaBateria = true
        )
        assertEquals(200, res.pausaEntreBlocosMs)
        assertFalse(res.reduzirCarga)
    }

    @Test
    fun alertaTermicoModeradoESeveroAumentamPausaEReduzemCarga() {
        val moderado = PoliticaTermicaConversao.calcularDescanso(
            sdkInt = Build.VERSION_CODES.Q,
            statusTermico = PowerManager.THERMAL_STATUS_MODERATE,
            modoEconomiaBateria = false
        )
        assertEquals(500, moderado.pausaEntreBlocosMs)
        assertTrue(moderado.reduzirCarga)

        val severo = PoliticaTermicaConversao.calcularDescanso(
            sdkInt = Build.VERSION_CODES.Q,
            statusTermico = PowerManager.THERMAL_STATUS_SEVERE,
            modoEconomiaBateria = false
        )
        assertEquals(1_500, severo.pausaEntreBlocosMs)
        assertTrue(severo.reduzirCarga)
    }
}
