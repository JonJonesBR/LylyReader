package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.executarBloqueanteComCancelamento
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PythonTtsSynthesizerPoliticaTest {

    @Test
    fun apenasMotorEdgeUsaFilaParalela() {
        assertTrue(PythonTtsSynthesizer.usaFilaParalelaEdge("edge"))
        assertFalse(PythonTtsSynthesizer.usaFilaParalelaEdge("gemini"))
        assertFalse(PythonTtsSynthesizer.usaFilaParalelaEdge("openrouter"))
        assertFalse(PythonTtsSynthesizer.usaFilaParalelaEdge("auto"))
        assertFalse(PythonTtsSynthesizer.usaFilaParalelaEdge(""))
    }

    @Test
    fun edgePermiteDuasChamadasEmParaleloEEnfileiraATerceira() = runBlocking {
        val filaUnica = Mutex()
        val filaEdge = Semaphore(PythonTtsSynthesizer.CONCORRENCIA_EDGE_GUIADA)
        val ativas = AtomicInteger(0)
        val pico = AtomicInteger(0)
        val duasDentro = CompletableDeferred<Unit>()
        val liberarPrimeiras = CompletableDeferred<Unit>()

        val jobs = (1..3).map { idx ->
            async {
                PythonTtsSynthesizer.executarComPolitica("edge", filaUnica, filaEdge) {
                    val agora = ativas.incrementAndGet()
                    pico.updateAndGet { prev -> maxOf(prev, agora) }
                    if (agora >= 2 && !duasDentro.isCompleted) {
                        duasDentro.complete(Unit)
                    }
                    if (idx <= 2) {
                        liberarPrimeiras.await()
                    }
                    ativas.decrementAndGet()
                    idx
                }
            }
        }

        duasDentro.await()
        // Com 2 dentro e a 3ª aguardando o semáforo, o pico tem de ser exatamente 2.
        delay(30)
        assertEquals(2, pico.get())

        liberarPrimeiras.complete(Unit)
        assertEquals(listOf(1, 2, 3), jobs.awaitAll())
        assertEquals(2, pico.get())
    }

    @Test
    fun geminiMantemSerializacaoEstrita() = runBlocking {
        val filaUnica = Mutex()
        val filaEdge = Semaphore(PythonTtsSynthesizer.CONCORRENCIA_EDGE_GUIADA)
        val ativas = AtomicInteger(0)
        val pico = AtomicInteger(0)

        val jobs = (1..3).map { idx ->
            async {
                PythonTtsSynthesizer.executarComPolitica("gemini", filaUnica, filaEdge) {
                    val agora = ativas.incrementAndGet()
                    pico.updateAndGet { prev -> maxOf(prev, agora) }
                    delay(20)
                    ativas.decrementAndGet()
                    idx
                }
            }
        }

        assertEquals(listOf(1, 2, 3), jobs.awaitAll())
        assertEquals(1, pico.get())
    }

    @Test
    fun cancelamentoLiberaVagaDaFilaEdge() = runBlocking {
        val filaUnica = Mutex()
        val filaEdge = Semaphore(PythonTtsSynthesizer.CONCORRENCIA_EDGE_GUIADA)
        val duasDentro = AtomicInteger(0)
        val liberadas = CompletableDeferred<Unit>()
        val travado = CompletableDeferred<Unit>()

        val job1 = async {
            PythonTtsSynthesizer.executarComPolitica("edge", filaUnica, filaEdge) {
                if (duasDentro.incrementAndGet() == 2) liberadas.complete(Unit)
                travado.await()
            }
        }
        val job2 = async {
            PythonTtsSynthesizer.executarComPolitica("edge", filaUnica, filaEdge) {
                if (duasDentro.incrementAndGet() == 2) liberadas.complete(Unit)
                travado.await()
            }
        }

        liberadas.await()
        job1.cancel(CancellationException("pulo de capítulo"))
        runCatching { job1.await() }

        // Com uma vaga liberada pelo cancelamento de job1, a 3ª chamada precisa entrar mesmo com job2 ativo.
        val job3 = async {
            PythonTtsSynthesizer.executarComPolitica("edge", filaUnica, filaEdge) {
                "ok"
            }
        }
        assertEquals("ok", job3.await())

        travado.complete(Unit)
        job2.await()
    }

    @Test
    fun vigiaDisparaCancelamentoEmVooNoDispatcherIoEPropagaCancellationException() = runBlocking {
        val threadChamadora = Thread.currentThread().name
        val entrouNoBloqueio = CountDownLatch(1)
        val destravarChamada = CountDownLatch(1)
        val cancelamentoChamado = AtomicBoolean(false)
        val threadCancelamento = AtomicReference<String>("")

        val job = async(Dispatchers.Default) {
            executarBloqueanteComCancelamento(
                dispatcher = Dispatchers.IO,
                aoCancelar = {
                    threadCancelamento.set(Thread.currentThread().name)
                    cancelamentoChamado.set(true)
                    destravarChamada.countDown()
                }
            ) {
                entrouNoBloqueio.countDown()
                destravarChamada.await(5, TimeUnit.SECONDS)
                "erro-simulado-apos-cancel"
            }
        }

        assertTrue(entrouNoBloqueio.await(3, TimeUnit.SECONDS))
        job.cancel(CancellationException("pulo de capítulo"))

        val falha = runCatching { job.await() }.exceptionOrNull()
        assertTrue(falha is CancellationException)
        assertTrue(cancelamentoChamado.get())
        assertNotEquals(threadChamadora, threadCancelamento.get())
    }

    @Test
    fun vigiaNaoDisparaCancelamentoQuandoChamadaBloqueanteConcluiNormalmente() = runBlocking {
        val cancelamentoChamado = AtomicBoolean(false)
        val resultado = executarBloqueanteComCancelamento(
            dispatcher = Dispatchers.IO,
            aoCancelar = { cancelamentoChamado.set(true) }
        ) {
            "concluido"
        }

        assertEquals("concluido", resultado)
        assertFalse(cancelamentoChamado.get())
    }
}
