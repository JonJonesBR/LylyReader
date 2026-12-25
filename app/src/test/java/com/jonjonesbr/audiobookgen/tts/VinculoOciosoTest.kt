package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import io.mockk.mockk
import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VinculoOciosoTest {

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
    }

    private fun novaConexao(): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    @Test
    fun desconectaAposPrazoDeOciosidade() {
        val ctx = mockk<Context>(relaxed = true)
        val agendador = AgendadorFake()
        var conexaoAtiva: ServiceConnection? = novaConexao()
        val desvinculadas = mutableListOf<ServiceConnection>()
        val vinculo = VinculoOcioso(
            nomeProcesso = ":teste",
            extrairConexao = { conexaoAtiva.also { conexaoAtiva = null } },
            agendarTarefa = agendador::agendar,
            desvincular = { _, conn -> desvinculadas.add(conn) }
        )

        vinculo.iniciar()
        vinculo.terminar(ctx)

        assertEquals(1, agendador.tarefas.size)
        assertEquals(OCIOSIDADE_VINCULO_MINUTOS, agendador.tarefas[0].atraso)
        assertEquals(TimeUnit.MINUTES, agendador.tarefas[0].unidade)
        assertTrue(desvinculadas.isEmpty())

        agendador.tarefas[0].disparar()
        assertEquals(1, desvinculadas.size)
    }

    @Test
    fun novaSinteseCancelaTimerAntigoENaoDesconectaEmUso() {
        val ctx = mockk<Context>(relaxed = true)
        val agendador = AgendadorFake()
        var conexaoAtiva: ServiceConnection? = novaConexao()
        val desvinculadas = mutableListOf<ServiceConnection>()
        val vinculo = VinculoOcioso(
            nomeProcesso = ":teste",
            extrairConexao = { conexaoAtiva.also { conexaoAtiva = null } },
            agendarTarefa = agendador::agendar,
            desvincular = { _, conn -> desvinculadas.add(conn) }
        )

        vinculo.iniciar()
        vinculo.terminar(ctx)
        val antiga = agendador.tarefas[0]

        vinculo.iniciar()
        assertTrue(antiga.cancelada)
        assertFalse(vinculo.desconectarAgoraSeOcioso(ctx))

        // Mesmo se a tarefa antiga disparar, não pode soltar o vínculo ativo.
        antiga.disparar()
        assertTrue(desvinculadas.isEmpty())

        vinculo.terminar(ctx)
        assertTrue(vinculo.desconectarAgoraSeOcioso(ctx))
        assertEquals(1, desvinculadas.size)
    }

    @Test
    fun chamadasSobrepostasSoAgendamQuandoUltimaTermina() {
        val ctx = mockk<Context>(relaxed = true)
        val agendador = AgendadorFake()
        var conexaoAtiva: ServiceConnection? = novaConexao()
        val desvinculadas = mutableListOf<ServiceConnection>()
        val vinculo = VinculoOcioso(
            nomeProcesso = ":teste",
            extrairConexao = { conexaoAtiva.also { conexaoAtiva = null } },
            agendarTarefa = agendador::agendar,
            desvincular = { _, conn -> desvinculadas.add(conn) }
        )

        vinculo.iniciar()
        vinculo.iniciar()
        vinculo.terminar(ctx)
        assertTrue(agendador.tarefas.isEmpty())
        assertFalse(vinculo.desconectarAgoraSeOcioso(ctx))

        vinculo.terminar(ctx)
        assertEquals(1, agendador.tarefas.size)
        agendador.tarefas[0].disparar()
        assertEquals(1, desvinculadas.size)
    }

    @Test
    fun desconectarOciososPreservaMotorAtivoELiberaOsDemais() {
        val ctx = mockk<Context>(relaxed = true)
        val desconectados = mutableListOf<String>()
        val motorA = object : ClienteDeProcessoIsolado {
            override fun desconectarSeOcioso(appContext: Context) {
                desconectados.add("A")
            }
        }
        val motorB = object : ClienteDeProcessoIsolado {
            override fun desconectarSeOcioso(appContext: Context) {
                desconectados.add("B")
            }
        }
        val motorC = object : ClienteDeProcessoIsolado {
            override fun desconectarSeOcioso(appContext: Context) {
                desconectados.add("C")
            }
        }

        ProcessosDeSintese.desconectarOciosos(listOf(motorA, motorB, motorC), ctx, exceto = motorB)
        assertEquals(listOf("A", "C"), desconectados)

        desconectados.clear()
        ProcessosDeSintese.desconectarOciosos(listOf(motorA, motorB, motorC), ctx)
        assertEquals(listOf("A", "B", "C"), desconectados)
    }
}
