package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

class LiberacaoOciosaTest {

    @Test fun `libera quando nada esta em uso e solta a trava`() {
        val trava = ReentrantLock()
        var liberou = 0
        assertTrue(trava.liberarSeLivre(AtomicInteger(0)) { liberou++ })
        assertEquals(1, liberou)
        assertFalse(trava.isLocked)
    }

    @Test fun `nao libera com sintese em andamento`() {
        val trava = ReentrantLock()
        var liberou = false
        assertFalse(trava.liberarSeLivre(AtomicInteger(1)) { liberou = true })
        assertFalse(liberou)
        assertFalse(trava.isLocked)
    }

    @Test fun `com a trava ocupada por outra thread volta na hora sem esperar`() {
        val trava = ReentrantLock()
        val segurando = CountDownLatch(1)
        val soltar = CountDownLatch(1)
        val outra = thread {
            trava.lock()
            try {
                segurando.countDown()
                soltar.await(5, TimeUnit.SECONDS)
            } finally {
                trava.unlock()
            }
        }
        assertTrue(segurando.await(5, TimeUnit.SECONDS))
        var liberou = false
        val inicio = System.nanoTime()
        assertFalse(trava.liberarSeLivre(AtomicInteger(0)) { liberou = true })
        val esperouMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio)
        soltar.countDown()
        outra.join()
        assertFalse(liberou)
        assertTrue("esperou $esperouMs ms", esperouMs < 1_000)
    }

    @Test fun `nao libera com multiplas sinteses ativas`() {
        val trava = ReentrantLock()
        var liberou = false
        assertFalse(trava.liberarSeLivre(AtomicInteger(2)) { liberou = true })
        assertFalse(liberou)
        assertFalse(trava.isLocked)
    }

    @Test fun `se excecao ao liberar solta a trava`() {
        val trava = ReentrantLock()
        val erro = runCatching {
            trava.liberarSeLivre(AtomicInteger(0)) { error("falha ao liberar") }
        }
        assertTrue(erro.isFailure)
        assertFalse(trava.isLocked)
    }

    @Test fun `nao libera quando emUso sobe entre a primeira checagem e a trava`() {
        val emUso = AtomicInteger(0)
        val trava = object : ReentrantLock() {
            override fun tryLock(): Boolean {
                val pegou = super.tryLock()
                if (pegou) emUso.incrementAndGet()
                return pegou
            }
        }
        var liberou = false
        assertFalse(trava.liberarSeLivre(emUso) { liberou = true })
        assertFalse(liberou)
        assertFalse(trava.isLocked)
        assertEquals(1, emUso.get())
    }

    @Test
    @Suppress("DEPRECATION")
    fun `deveLiberarModeloSobPressao ignora moderado e reage a partir de running low`() {
        assertFalse(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertTrue(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(deveLiberarModeloSobPressao(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test fun `alivio ocioso agenda com atraso e cancela tarefa anterior ao reagendar`() {
        val trava = ReentrantLock()
        val emUso = AtomicInteger(0)
        val agendadas = mutableListOf<Pair<Runnable, Long>>()
        val canceladas = mutableListOf<Runnable>()
        var liberacoes = 0
        val alivio = AlivioOciosoDeMotor(
            trava = trava,
            emUso = emUso,
            atrasoMs = OCIOSIDADE_MODELO_MS,
            agendarNaMain = { tarefa, atraso -> agendadas += tarefa to atraso },
            cancelarNaMain = { canceladas += it },
            liberar = { liberacoes++ },
        )

        alivio.agendar()
        alivio.agendar()

        assertEquals(2, agendadas.size)
        assertEquals(OCIOSIDADE_MODELO_MS, agendadas[0].second)
        assertEquals(listOf(agendadas[0].first), canceladas)

        agendadas[1].first.run()
        assertEquals(1, liberacoes)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `alivio sob trim memory libera imediatamente quando ocioso e cancela timer`() {
        val trava = ReentrantLock()
        val emUso = AtomicInteger(0)
        val agendadas = mutableListOf<Runnable>()
        val canceladas = mutableListOf<Runnable>()
        var liberacoes = 0
        val alivio = AlivioOciosoDeMotor(
            trava = trava,
            emUso = emUso,
            agendarNaMain = { tarefa, _ -> agendadas += tarefa },
            cancelarNaMain = { canceladas += it },
            liberar = { liberacoes++ },
        )

        alivio.agendar()
        assertFalse(alivio.aoTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertEquals(0, liberacoes)
        assertTrue(canceladas.isEmpty())

        assertTrue(alivio.aoTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(1, liberacoes)
        assertEquals(agendadas, canceladas)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `alivio sob trim memory nao libera nem cancela timer quando sintese esta ativa`() {
        val trava = ReentrantLock()
        val emUso = AtomicInteger(1)
        val canceladas = mutableListOf<Runnable>()
        var liberacoes = 0
        val alivio = AlivioOciosoDeMotor(
            trava = trava,
            emUso = emUso,
            agendarNaMain = { _, _ -> },
            cancelarNaMain = { canceladas += it },
            liberar = { liberacoes++ },
        )

        alivio.agendar()
        assertFalse(alivio.aoTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertEquals(0, liberacoes)
        assertTrue(canceladas.isEmpty())
    }

    @Test fun `agendar aceita atraso reduzido para pre-aquecimento`() {
        val agendadas = mutableListOf<Pair<Runnable, Long>>()
        val alivio = AlivioOciosoDeMotor(
            trava = ReentrantLock(),
            emUso = AtomicInteger(0),
            atrasoMs = OCIOSIDADE_MODELO_MS,
            agendarNaMain = { tarefa, atraso -> agendadas += tarefa to atraso },
            cancelarNaMain = {},
            liberar = {},
        )

        alivio.agendar(OCIOSIDADE_PRE_AQUECIMENTO_MS)
        assertEquals(1, agendadas.size)
        assertEquals(OCIOSIDADE_PRE_AQUECIMENTO_MS, agendadas[0].second)
    }
}
