package com.jonjonesbr.audiobookgen.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GravadorDaFilaTest {

    private fun item(id: String, status: QueueStatus = QueueStatus.PENDENTE) = QueueItem(
        id = id,
        nome = "$id.epub",
        caminhoLocal = "/tmp/$id.epub",
        status = status,
    )

    private fun entidade(id: String, status: QueueStatus = QueueStatus.PENDENTE) = QueueItemEntity(
        id = id,
        nome = "$id.epub",
        caminhoLocal = "/tmp/$id.epub",
        status = status.name,
        erro = null,
        motor = "edge",
        progressoPct = 0,
        criadoEmMillis = 1L,
        iniciadoEmMillis = null,
        finalizadoEmMillis = null,
        caminhoSaida = null,
    )

    @Test
    fun aAntesDeBMantemUltimaOrdemSalva() = runTest {
        val gravador = GravadorDaFila(this)
        var banco: List<QueueItem> = emptyList()
        val gerA = gravador.novaGeracao()
        val gerB = gravador.novaGeracao()

        assertTrue(gravador.gravar(gerA, listOf(item("a"))) { banco = it })
        assertTrue(gravador.gravar(gerB, listOf(item("b"))) { banco = it })

        assertEquals(listOf("b"), banco.map { it.id })
        assertEquals(gerB, gravador.geracaoConfirmada())
    }

    @Test
    fun bAntesDeADescartaGravacaoAntigaSemSobrescrever() = runTest {
        val gravador = GravadorDaFila(this)
        var banco: List<QueueItem> = emptyList()
        val barreiraA = CompletableDeferred<Unit>()
        val gerA = gravador.novaGeracao()
        val gerB = gravador.novaGeracao()

        val tarefaA = async {
            barreiraA.await()
            gravador.gravar(gerA, listOf(item("a"))) { banco = it }
        }
        assertTrue(gravador.gravar(gerB, listOf(item("b"))) { banco = it })
        barreiraA.complete(Unit)

        assertFalse(tarefaA.await())
        assertEquals(listOf("b"), banco.map { it.id })
        assertEquals(gerB, gravador.geracaoConfirmada())
    }

    @Test
    fun falhaDeGravacaoNaoAvancaGeracaoConfirmadaESinalizaErro() = runTest {
        val gravador = GravadorDaFila(this)
        var banco: List<QueueItem> = emptyList()
        val erroEsperado = IOException("falha no disco")
        var erroRecebido: Throwable? = null
        val gerA = gravador.novaGeracao()
        val gerB = gravador.novaGeracao()

        val jobFalha = gravador.gravarAssincrono(
            geracao = gerB,
            itens = listOf(item("b")),
            persistir = { throw erroEsperado },
            aoFalhar = { erroRecebido = it },
        )
        jobFalha.join()

        assertEquals(0L, gravador.geracaoConfirmada())
        assertSame(erroEsperado, gravador.ultimaFalha.value)
        assertSame(erroEsperado, erroRecebido)

        // Como B falhou, A ainda não foi superada por uma gravação confirmada.
        assertTrue(gravador.gravar(gerA, listOf(item("a"))) { banco = it })
        assertEquals(listOf("a"), banco.map { it.id })
        assertEquals(gerA, gravador.geracaoConfirmada())
        assertNull(gravador.ultimaFalha.value)
    }

    @Test
    fun cancelamentoPropagaSemAvancarGeracaoConfirmada() = runTest {
        val gravador = GravadorDaFila(this)
        val ger = gravador.novaGeracao()
        var capturou = false

        try {
            gravador.gravar(ger, listOf(item("a"))) { throw CancellationException("cancelado") }
        } catch (_: CancellationException) {
            capturou = true
        }

        assertTrue(capturou)
        assertEquals(0L, gravador.geracaoConfirmada())
    }

    @Test
    fun leituraComNormalizacaoNaoSobrescreveGravacaoMaisNovaConfirmada() = runTest {
        val gravador = GravadorDaFila(this)
        val leuBanco = CompletableDeferred<Unit>()
        val liberarLeitura = CompletableDeferred<Unit>()

        val dao = object : QueueItemDao {
            var linhas: List<QueueItemEntity> = listOf(entidade("antigo", QueueStatus.PROCESSANDO))
            override suspend fun getAll(): List<QueueItemEntity> {
                leuBanco.complete(Unit)
                liberarLeitura.await()
                return linhas
            }
            override suspend fun count(): Int = linhas.size
            override suspend fun clear() {
                linhas = emptyList()
            }
            override suspend fun insertAll(items: List<QueueItemEntity>) {
                linhas = linhas + items
            }
        }
        val repo = QueueRepository(dao, gravador)

        val leitura = async { repo.loadItems(PrefsEmMemoria()) }
        leuBanco.await()

        val gerNova = gravador.novaGeracao()
        assertTrue(repo.replaceAll(listOf(item("novo")), gerNova))
        liberarLeitura.complete(Unit)
        leitura.await()

        assertEquals(listOf("novo"), dao.linhas.map { it.id })
        assertEquals(gerNova, gravador.geracaoConfirmada())
    }

    @Test
    fun leituraComNormalizacaoNaoSobrescreveGravacaoPedidaAntesEConfirmadaDuranteALeitura() = runTest {
        val gravador = GravadorDaFila(this)
        val gerPendente = gravador.novaGeracao()
        val leuBanco = CompletableDeferred<Unit>()
        val liberarLeitura = CompletableDeferred<Unit>()

        val dao = object : QueueItemDao {
            var linhas: List<QueueItemEntity> = listOf(entidade("antigo", QueueStatus.PROCESSANDO))
            override suspend fun getAll(): List<QueueItemEntity> {
                leuBanco.complete(Unit)
                liberarLeitura.await()
                return linhas
            }
            override suspend fun count(): Int = linhas.size
            override suspend fun clear() {
                linhas = emptyList()
            }
            override suspend fun insertAll(items: List<QueueItemEntity>) {
                linhas = linhas + items
            }
        }
        val repo = QueueRepository(dao, gravador)

        val leitura = async { repo.loadItems(PrefsEmMemoria()) }
        leuBanco.await()

        assertTrue(repo.replaceAll(listOf(item("novo")), gerPendente))
        liberarLeitura.complete(Unit)
        leitura.await()

        assertEquals(listOf("novo"), dao.linhas.map { it.id })
        assertEquals(gerPendente, gravador.geracaoConfirmada())
    }

    @Test
    fun mutacaoDuranteLeituraInvalidaVersaoDeMutacao() {
        val gravador = GravadorDaFila()
        val antes = gravador.versaoMutacaoAtual()
        gravador.registrarMutacao()
        assertTrue(gravador.versaoMutacaoAtual() > antes)
    }
}
