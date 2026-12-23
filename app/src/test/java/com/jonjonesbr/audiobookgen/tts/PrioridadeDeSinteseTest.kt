package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** Prioridade da síntese: a regra é pura; o controle recebe ler/definir injetados, sem API do Android. */
class PrioridadeDeSinteseTest {

    /** Controle com uma thread fictícia: [nice] é o valor atual, [definidos] guarda cada ajuste. */
    private class ThreadFalsa(var nice: Int? = 0) {
        val definidos = mutableListOf<Int>()
        var falharAoDefinir = false

        val controle = ControlePrioridade(
            ler = { nice },
            definir = {
                if (falharAoDefinir) error("EPERM")
                definidos += it
                nice = it
            },
        )
    }

    @Test
    fun prioridadeAplicavelBaixaAteONiceDaSintese() {
        assertEquals(NICE_DA_SINTESE, prioridadeAplicavel(0))
        assertEquals(5, prioridadeAplicavel(0))
    }

    @Test
    fun prioridadeAplicavelNaoElevaQuemJaEstaMaisBaixa() {
        assertEquals(10, prioridadeAplicavel(10))
        assertEquals(19, prioridadeAplicavel(19))
    }

    @Test
    fun prioridadeAplicavelDeixaQuemJaEstaNoNiceDaSintese() {
        assertEquals(NICE_DA_SINTESE, prioridadeAplicavel(NICE_DA_SINTESE))
    }

    @Test
    fun controleBaixaEDevolveAPrioridadeAnterior() {
        val thread = ThreadFalsa(nice = 0)
        val anterior = thread.controle.baixar()
        assertEquals(0, anterior)
        assertEquals(listOf(NICE_DA_SINTESE), thread.definidos)
    }

    @Test
    fun controleRestauraAAnteriorNoFim() {
        val thread = ThreadFalsa(nice = -4)
        val anterior = thread.controle.baixar()
        thread.controle.restaurar(anterior)
        assertEquals(listOf(NICE_DA_SINTESE, -4), thread.definidos)
    }

    @Test
    fun controleNaoAjustaThreadJaMaisBaixa() {
        val thread = ThreadFalsa(nice = 10)
        thread.controle.baixar()
        assertTrue(thread.definidos.isEmpty())
    }

    @Test
    fun controleSemLeituraNaoAjustaNemRestaura() {
        val thread = ThreadFalsa(nice = null)
        val anterior = thread.controle.baixar()
        thread.controle.restaurar(anterior)
        assertNull(anterior)
        assertTrue(thread.definidos.isEmpty())
    }

    @Test
    fun falhaAoLerNaoDerrubaEDaSemValor() {
        val controle = ControlePrioridade(ler = { error("sem acesso") }, definir = { })
        assertNull(controle.baixar())
    }

    @Test
    fun falhaAoDefinirNaoDerrubaABaixa() {
        val thread = ThreadFalsa(nice = 0)
        thread.falharAoDefinir = true
        assertEquals(0, thread.controle.baixar())
    }

    @Test
    fun falhaAoRestaurarNaoDerrubaAVolta() {
        val thread = ThreadFalsa(nice = 0)
        thread.controle.baixar()
        thread.falharAoDefinir = true
        thread.controle.restaurar(0)
        assertEquals(listOf(NICE_DA_SINTESE), thread.definidos)
    }

    @Test
    fun comPrioridadeDeSinteseDevolveORetornoDoBloco() {
        assertEquals(42, comPrioridadeDeSintese { 42 })
    }

    @Test
    fun comPrioridadeDeSinteseDeixaAExcecaoSair() {
        val resultado = runCatching { comPrioridadeDeSintese<Unit> { error("falha da síntese") } }
        assertTrue(resultado.isFailure)
    }

    @Test
    fun elementoBaixaAoEntrarEDevolveAoSair() {
        val thread = ThreadFalsa(nice = 0)
        val elemento = ElementoDePrioridadeDeSintese(thread.controle)
        val estado = elemento.updateThreadContext(EmptyCoroutineContext)
        assertEquals(0, estado)
        elemento.restoreThreadContext(EmptyCoroutineContext, estado)
        assertEquals(listOf(NICE_DA_SINTESE, 0), thread.definidos)
    }

    @Test
    fun elementoSemLeituraNaoAjustaNaTroca() {
        val thread = ThreadFalsa(nice = null)
        val elemento = ElementoDePrioridadeDeSintese(thread.controle)
        val estado = elemento.updateThreadContext(EmptyCoroutineContext)
        elemento.restoreThreadContext(EmptyCoroutineContext, estado)
        assertTrue(thread.definidos.isEmpty())
    }
}
