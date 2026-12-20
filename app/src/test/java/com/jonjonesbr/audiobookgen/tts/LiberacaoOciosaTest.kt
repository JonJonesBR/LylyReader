package com.jonjonesbr.audiobookgen.tts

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
}
