package com.jonjonesbr.audiobookgen.tts

import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeloOciosoTest {

    private class TarefaFake(
        val acao: Runnable,
        val atraso: Long,
        val unidade: TimeUnit
    ) : ScheduledFuture<Unit> {
        var cancelada = false
        var executada = false

        fun disparar() {
            executada = true
            acao.run()
        }

        override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
            cancelada = true
            return true
        }

        override fun isCancelled(): Boolean = cancelada
        override fun isDone(): Boolean = executada || cancelada
        override fun get(): Unit = Unit
        override fun get(timeout: Long, unit: TimeUnit): Unit = Unit
        override fun getDelay(unit: TimeUnit): Long = unit.convert(atraso, unidade)
        override fun compareTo(other: Delayed): Int = 0
    }

    private class AgendadorFake {
        val tarefas = mutableListOf<TarefaFake>()

        fun agendar(acao: Runnable, atraso: Long, unidade: TimeUnit): ScheduledFuture<*> =
            TarefaFake(acao, atraso, unidade).also { tarefas.add(it) }

        fun dispararTodas() {
            tarefas.toList().forEach { it.disparar() }
        }
    }

    @Test
    fun iniciarETerminarLiberaAposPrazoDeOciosidade() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.terminar()

        assertEquals(1, agendador.tarefas.size)
        assertEquals(3L, agendador.tarefas[0].atraso)
        assertEquals(TimeUnit.MINUTES, agendador.tarefas[0].unidade)
        assertEquals(0, liberacoes)

        agendador.tarefas[0].disparar()
        assertEquals(1, liberacoes)
    }

    @Test
    fun novaSinteseAntesDoPrazoCancelaTimerAntigoENaoLibera() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.terminar()
        val antiga = agendador.tarefas[0]

        modelo.iniciar()
        assertTrue(antiga.cancelada)

        // Simula o timer antigo disparando mesmo após cancelado.
        antiga.disparar()
        assertEquals(0, liberacoes)

        modelo.terminar()
        assertEquals(2, agendador.tarefas.size)
        assertEquals(3L, agendador.tarefas[1].atraso)
        agendador.tarefas[1].disparar()
        assertEquals(1, liberacoes)
    }

    @Test
    fun duasSintesesSobrepostasSoAgendamQuandoUltimaTermina() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.iniciar()
        modelo.terminar()
        assertTrue(agendador.tarefas.isEmpty())

        modelo.terminar()
        assertEquals(1, agendador.tarefas.size)
        agendador.tarefas[0].disparar()
        assertEquals(1, liberacoes)
    }

    @Test
    fun encerrarEmUsoNaoLiberaAteTerminar() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.encerrar()
        assertTrue(agendador.tarefas.isEmpty())
        assertEquals(0, liberacoes)

        modelo.terminar()
        assertEquals(1, agendador.tarefas.size)
        assertEquals(0L, agendador.tarefas[0].atraso)
        agendador.tarefas[0].disparar()
        assertEquals(1, liberacoes)
    }

    @Test
    fun encerrarDuasVezesLiberaNoMaximoUmaVez() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.terminar()
        modelo.encerrar()
        modelo.encerrar()

        assertTrue(agendador.tarefas[0].cancelada)
        assertTrue(agendador.tarefas[1].cancelada)
        assertFalse(agendador.tarefas[2].cancelada)
        assertEquals(0L, agendador.tarefas[2].atraso)

        agendador.dispararTodas()
        assertEquals(1, liberacoes)

        // Novo encerrar depois de já liberado não agenda nem libera novamente.
        val totalAntes = agendador.tarefas.size
        modelo.encerrar()
        assertEquals(totalAntes, agendador.tarefas.size)
        assertEquals(1, liberacoes)
    }

    @Test
    fun novaSinteseDepoisDeEncerrarReativaPrazoNormal() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.terminar()
        modelo.encerrar()
        agendador.dispararTodas()
        assertEquals(1, liberacoes)

        modelo.iniciar()
        modelo.terminar()
        val ultima = agendador.tarefas.last()
        assertEquals(3L, ultima.atraso)
        assertEquals(TimeUnit.MINUTES, ultima.unidade)
        ultima.disparar()
        assertEquals(2, liberacoes)
    }

    @Test
    fun liberarAgoraSeOciosoDescarregaImediatamenteEMantemPrazoNaProximaSintese() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.terminar()
        val ociosa = agendador.tarefas[0]

        modelo.liberarAgoraSeOcioso()
        assertTrue(ociosa.cancelada)
        assertEquals(2, agendador.tarefas.size)
        assertEquals(0L, agendador.tarefas[1].atraso)

        agendador.tarefas[1].disparar()
        assertEquals(1, liberacoes)

        // Chamada repetida após já liberado não re-agenda.
        modelo.liberarAgoraSeOcioso()
        assertEquals(2, agendador.tarefas.size)

        // Nova síntese segue com o prazo normal de ociosidade (não ficou marcado como encerrado).
        modelo.iniciar()
        modelo.terminar()
        assertEquals(3L, agendador.tarefas.last().atraso)
    }

    @Test
    fun liberarAgoraSeOciosoIgnoraEnquantoSinteseEstaEmUso() {
        val agendador = AgendadorFake()
        var liberacoes = 0
        val modelo = ModeloOcioso(agendador::agendar) { liberacoes++ }

        modelo.iniciar()
        modelo.liberarAgoraSeOcioso()
        assertTrue(agendador.tarefas.isEmpty())
        assertEquals(0, liberacoes)

        // Ao terminar a síntese, agenda o prazo normal (não imediato).
        modelo.terminar()
        assertEquals(1, agendador.tarefas.size)
        assertEquals(3L, agendador.tarefas[0].atraso)
    }
}
