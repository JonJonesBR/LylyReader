package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoresPersonalizadasTest {
    @Test
    fun hexAceitaPretoBrancoESustentaSeisDigitos() {
        assertEquals(-0x1000000, lerHex(" #000000 "))
        assertEquals(-1, lerHex("ffFFFF"))
        listOf("", "fff", "#12345678", "12x456", "-23456").forEach { assertNull(lerHex(it)) }
    }

    @Test
    fun zeroTransparenteNaoConfundeComPadraoEPerfilPreservaEstilo() {
        val cores = CoresLeitura(estilo = EstiloGrifo.CONTORNO)
            .comCor(Camada.PAPEL, 0)
            .comCor(Camada.BARRA, 0)
            .comCor(Camada.TRECHO, 0x5599AABB)
        val perfil = ReaderUiState(coresLeitura = cores).salvarAparencia()
        assertEquals(cores, ReaderUiState().comAparencia(perfil).tipografia.coresLeitura)
        assertEquals(0, cores.cores[Camada.BARRA])
        assertEquals(-0x1000000, cores.cores[Camada.PAPEL])
        assertNull(cores.comCor(Camada.BARRA, null).cores[Camada.BARRA])
        assertEquals(setOf(Camada.PAPEL), cores.unificar().cores.keys)
        assertEquals(EstiloGrifo.CONTORNO, cores.unificar().estilo)
    }

    @Test
    fun descartaCoresDesconhecidasSemPerderAsValidas() {
        val dados = JSONObject().put("estilo", "?").put("TEXTO", "x").put("PALAVRA", 0)
        assertEquals(CoresLeitura(mapOf(Camada.PALAVRA to 0)), CoresLeitura.ler(dados))
        assertEquals(CoresApp(), CoresApp.ler(JSONObject().put("menus", "x")))
    }
}
