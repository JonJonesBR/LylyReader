package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

private const val TICK_MS = 500L
private const val MINUTO_MS = 60_000L

class ContadorDeEscutaTest {

    private var relogioMs = 1_000_000L
    private var registro = RegistroDeEstatisticas()
    private val contador = ContadorDeEscuta { registro }
    private var minutos = 0

    private fun tocar(duracaoMs: Long, em: ContadorDeEscuta = contador) {
        repeat((duracaoMs / TICK_MS).toInt()) {
            relogioMs += TICK_MS
            minutos += em.somar(TICK_MS)
        }
    }

    private fun definir(ligado: Boolean) {
        registro = RegistroDeEstatisticas(ligado, relogioMs)
    }

    @Test
    fun umMinutoLigadoCincoDesligadoEUmLigadoSomamDois() {
        tocar(MINUTO_MS)
        definir(false)
        tocar(5 * MINUTO_MS)
        definir(true)
        tocar(MINUTO_MS)
        assertEquals(2, minutos)
    }

    @Test
    fun desligarEReligarComOPlayerPausadoDescartaAFracao() {
        tocar(MINUTO_MS / 2)
        definir(false)
        relogioMs += MINUTO_MS
        definir(true)
        tocar(MINUTO_MS / 2)
        assertEquals(0, minutos)
        tocar(MINUTO_MS / 2)
        assertEquals(1, minutos)
    }

    @Test
    fun contadorRecriadoDuranteAPausaNaoConta() {
        definir(false)
        tocar(2 * MINUTO_MS, ContadorDeEscuta { registro })
        assertEquals(0, minutos)
    }

    @Test
    fun zerarDescartaAFracaoDoLivroAnterior() {
        tocar(MINUTO_MS / 2)
        contador.zerar()
        tocar(MINUTO_MS / 2)
        assertEquals(0, minutos)
    }

    @Test
    fun intervaloVisivelRespeitaAPausaEOReinicio() {
        assertEquals(100L, RegistroDeEstatisticas().inicioContavel(100L, 900L))
        assertEquals(0L, RegistroDeEstatisticas(ligado = false, mudouEmMs = 500L).inicioContavel(100L, 900L))
        assertEquals(500L, RegistroDeEstatisticas(mudouEmMs = 500L).inicioContavel(100L, 900L))
        assertEquals(100L, RegistroDeEstatisticas(mudouEmMs = 50L).inicioContavel(100L, 900L))
    }
}
