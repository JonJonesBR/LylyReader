package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliticaRetomadaGuiadaTest {

    @Test
    fun perdaTemporariaSeguidaDePausaExplicitaNaoRetomaNoGanho() {
        val politica = PoliticaRetomadaGuiada()
        assertTrue(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = true))
        assertTrue(politica.esperaFoco)

        politica.cancelarRetomada()

        assertFalse(politica.esperaFoco)
        assertNull(politica.tokenComRetomada)
        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
    }

    @Test
    fun perdaTemporariaSeguidaDeTrocaParaOutraSessaoNaoRetomaSessaoNova() {
        val politica = PoliticaRetomadaGuiada()
        assertTrue(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = true))

        politica.aoTrocarSessao(novoToken = 2L)

        assertFalse(politica.aoGanharFoco(tokenAtual = 2L, pausado = true))
    }

    @Test
    fun ganhoComTokenAntigoNuncaRetomaSessaoNovaMesmoSemAoTrocarSessao() {
        val politica = PoliticaRetomadaGuiada()
        assertTrue(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = true))

        assertFalse(politica.aoGanharFoco(tokenAtual = 2L, pausado = true))
    }

    @Test
    fun chamadaDepoisPerdaDeFocoEFimDaChamadaAntesDoGanhoRetomaUmaUnicaVez() {
        val politica = PoliticaRetomadaGuiada()
        assertEquals(
            AcaoInterrupcao.PAUSAR,
            politica.aoMudarChamada(chamadaAtiva = true, tokenAtual = 1L, tocando = true, pausado = false),
        )
        assertFalse(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = false))

        assertEquals(
            AcaoInterrupcao.NENHUMA,
            politica.aoMudarChamada(chamadaAtiva = false, tokenAtual = 1L, tocando = false, pausado = true),
        )
        assertTrue(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
    }

    @Test
    fun chamadaDepoisPerdaDeFocoEGanhoAntesDoFimDaChamadaRetomaUmaUnicaVez() {
        val politica = PoliticaRetomadaGuiada()
        assertEquals(
            AcaoInterrupcao.PAUSAR,
            politica.aoMudarChamada(chamadaAtiva = true, tokenAtual = 1L, tocando = true, pausado = false),
        )
        assertFalse(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = false))

        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
        assertEquals(
            AcaoInterrupcao.RETOMAR,
            politica.aoMudarChamada(chamadaAtiva = false, tokenAtual = 1L, tocando = false, pausado = true),
        )
        assertEquals(
            AcaoInterrupcao.NENHUMA,
            politica.aoMudarChamada(chamadaAtiva = false, tokenAtual = 1L, tocando = false, pausado = true),
        )
    }

    @Test
    fun perdaTemporariaIsoladaRetomaUmaUnicaVez() {
        val politica = PoliticaRetomadaGuiada()
        assertTrue(politica.aoPerderFoco(retomarDepois = true, token = 1L, tocando = true))
        assertTrue(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
    }

    @Test
    fun perdaPermanenteCancelaRetomada() {
        val politica = PoliticaRetomadaGuiada()
        assertTrue(politica.aoPerderFoco(retomarDepois = false, token = 1L, tocando = true))
        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
    }

    @Test
    fun pausaExplicitaDuranteChamadaNaoRetomaAoTerminarChamada() {
        val politica = PoliticaRetomadaGuiada()
        assertEquals(
            AcaoInterrupcao.PAUSAR,
            politica.aoMudarChamada(chamadaAtiva = true, tokenAtual = 1L, tocando = true, pausado = false),
        )
        politica.cancelarRetomada()

        assertTrue(politica.esperaChamada)
        assertEquals(
            AcaoInterrupcao.NENHUMA,
            politica.aoMudarChamada(chamadaAtiva = false, tokenAtual = 1L, tocando = false, pausado = true),
        )
    }

    @Test
    fun naoRetomaQuandoFocoNuncaFoiPerdido() {
        val politica = PoliticaRetomadaGuiada()
        assertFalse(politica.aoGanharFoco(tokenAtual = 1L, pausado = true))
    }

    @Test
    fun focoAdiadoRetomaNoGanhoOuCancelaComPausaExplicita() {
        val politica = PoliticaRetomadaGuiada()
        politica.aoFocoAdiado(token = 5L)
        assertTrue(politica.aoGanharFoco(tokenAtual = 5L, pausado = true))
        assertFalse(politica.aoGanharFoco(tokenAtual = 5L, pausado = true))

        politica.aoFocoAdiado(token = 5L)
        politica.cancelarRetomada()
        assertFalse(politica.aoGanharFoco(tokenAtual = 5L, pausado = true))
    }

    @Test
    fun limparTudoZeraEstadoDeFocoChamadaEToken() {
        val politica = PoliticaRetomadaGuiada()
        politica.aoMudarChamada(chamadaAtiva = true, tokenAtual = 3L, tocando = true, pausado = false)
        politica.aoPerderFoco(retomarDepois = true, token = 3L, tocando = false)

        politica.limparTudo()

        assertFalse(politica.esperaFoco)
        assertFalse(politica.esperaChamada)
        assertNull(politica.tokenComRetomada)
    }

    @Test
    fun chamadaComSessaoJaPausadaNaoAutorizaRetomada() {
        val politica = PoliticaRetomadaGuiada()
        assertEquals(
            AcaoInterrupcao.NENHUMA,
            politica.aoMudarChamada(chamadaAtiva = true, tokenAtual = 1L, tocando = false, pausado = true),
        )
        assertEquals(
            AcaoInterrupcao.NENHUMA,
            politica.aoMudarChamada(chamadaAtiva = false, tokenAtual = 1L, tocando = false, pausado = true),
        )
    }
}
