package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.data.ERRO_FILA_INTERROMPIDA
import com.jonjonesbr.audiobookgen.data.PrefsEmMemoria
import com.jonjonesbr.audiobookgen.data.QueueItem
import com.jonjonesbr.audiobookgen.data.QueueStatus
import com.jonjonesbr.audiobookgen.data.isItemHistoricoFila
import com.jonjonesbr.audiobookgen.data.itensParaPersistir
import com.jonjonesbr.audiobookgen.service.QueueManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class QueueManagerPersistenciaTest {
    @Before
    fun setUp() {
        QueueManager.items.clear()
    }

    @After
    fun tearDown() {
        QueueManager.items.clear()
    }

    @Test
    fun salvarECarregarPelasPreferenciasRecuperaAFilaInteira() {
        val prefs = PrefsEmMemoria()
        val pendente = QueueManager.adicionar("a.epub", "/tmp/a.epub", "edge")
        val concluido = QueueManager.adicionar("b.epub", "/tmp/b.epub", "gemini")
        QueueManager.marcarConcluido(concluido.id, "/tmp/b.mp3")
        QueueManager.salvar(prefs)

        QueueManager.items.clear()
        QueueManager.carregar(prefs)

        assertEquals(listOf(pendente.id, concluido.id), QueueManager.items.map { it.id })
        val restaurado = QueueManager.items[1]
        assertEquals(QueueStatus.CONCLUIDO, restaurado.status)
        assertEquals("/tmp/b.mp3", restaurado.caminhoSaida)
        assertEquals("gemini", restaurado.motor)
    }

    @Test
    fun carregarSemNadaSalvoMantemAFilaAtual() {
        val item = QueueManager.adicionar("a.epub", "/tmp/a.epub")

        QueueManager.carregar(PrefsEmMemoria())

        assertEquals(listOf(item), QueueManager.items)
    }

    @Test
    fun jsonNuloOuEmBrancoDevolveListaVazia() {
        assertTrue(QueueManager.itemsFromJson(null).isEmpty())
        assertTrue(QueueManager.itemsFromJson("").isEmpty())
        assertTrue(QueueManager.itemsFromJson("   ").isEmpty())
    }

    @Test
    fun jsonInvalidoNaoQuebraERetornaListaVazia() {
        assertTrue(QueueManager.itemsFromJson("[{").isEmpty())
        assertTrue(QueueManager.itemsFromJson("{}").isEmpty())
        assertTrue(QueueManager.itemsFromJson("texto qualquer").isEmpty())
    }

    @Test
    fun entradaInvalidaNoMeioDescartaSoElaEMantemAsValidas() {
        val json = """[
            {"id":"a","nome":"um.epub","caminhoLocal":"/tmp/1.epub","status":"PENDENTE"},
            {"nome":"sem-id.epub","caminhoLocal":"/tmp/2.epub","status":"PENDENTE"},
            {"id":"c","nome":"tres.epub","caminhoLocal":"/tmp/3.epub","status":"CONCLUIDO"}
        ]"""

        val itens = QueueManager.itemsFromJson(json)

        assertEquals(listOf("a", "c"), itens.map { it.id })
        assertEquals("um.epub", itens[0].nome)
        assertEquals("tres.epub", itens[1].nome)
        assertEquals(QueueStatus.CONCLUIDO, itens[1].status)
    }

    @Test
    fun jsonCorrompidoNoMeioDaListaDevolveListaVazia() {
        assertTrue(QueueManager.itemsFromJson("""[{"id":"a","nome":"um.epub"""").isEmpty())
    }

    @Test
    fun idRepetidoMantemSoAPrimeiraOcorrencia() {
        val json = """[
            {"id":"x","nome":"primeiro.epub","caminhoLocal":"/tmp/1.epub","status":"PENDENTE"},
            {"id":"x","nome":"segundo.epub","caminhoLocal":"/tmp/2.epub","status":"CONCLUIDO"}
        ]"""

        val itens = QueueManager.itemsFromJson(json)

        assertEquals(1, itens.size)
        assertEquals("primeiro.epub", itens.single().nome)
        assertEquals(QueueStatus.PENDENTE, itens.single().status)
    }

    @Test
    fun statusDesconhecidoViraPendenteECamposAusentesTemValorPadrao() {
        val json = """[{"id":"x","nome":"a.epub","caminhoLocal":"/tmp/a.epub","status":"DESCONHECIDO"}]"""

        val item = QueueManager.itemsFromJson(json).single()

        assertEquals(QueueStatus.PENDENTE, item.status)
        assertEquals(0, item.progressoPct)
        assertNull(item.erro)
        assertNull(item.caminhoSaida)
    }

    @Test
    fun concluidoSemProgressoSalvoRestauraCemPorCento() {
        val json = """[{"id":"x","nome":"a.epub","caminhoLocal":"/tmp/a.epub","status":"CONCLUIDO"}]"""

        val item = QueueManager.itemsFromJson(json).single()

        assertEquals(QueueStatus.CONCLUIDO, item.status)
        assertEquals(100, item.progressoPct)
    }

    @Test
    fun processandoAntigoViraErroInterrompidoComMarcador() {
        val json = """[{"id":"x","nome":"a.epub","caminhoLocal":"/tmp/a.epub","status":"PROCESSANDO","progressoPct":30}]"""

        val item = QueueManager.itemsFromJson(json).single()

        assertEquals(QueueStatus.ERRO, item.status)
        assertEquals(ERRO_FILA_INTERROMPIDA, item.erro)
        assertEquals(30, item.progressoPct)
    }

    @Test
    fun historicoSalvoFicaComOsCinquentaUltimosItens() {
        for (i in 0 until 60) {
            val status = if (i % 2 == 0) QueueStatus.CONCLUIDO else QueueStatus.ERRO
            QueueManager.items.add(
                QueueItem(id = "item-$i", nome = "$i.epub", caminhoLocal = "/tmp/$i.epub", status = status)
            )
        }

        val json = QueueManager.toJson()
        QueueManager.items.clear()
        QueueManager.carregarJson(json)

        assertEquals(50, QueueManager.items.size)
        assertEquals("item-10", QueueManager.items.first().id)
        assertEquals("item-59", QueueManager.items.last().id)
    }

    @Test
    fun ativosNaoSaoDescartadosMesmoAcimaDeCinquenta() {
        val statusAtivos = listOf(QueueStatus.PENDENTE, QueueStatus.PROCESSANDO, QueueStatus.PAUSADO)
        for (qtd in listOf(49, 50, 51, 70)) {
            QueueManager.items.clear()
            val esperados = (0 until qtd).map { i ->
                QueueItem(
                    id = "ativo-$i",
                    nome = "$i.epub",
                    caminhoLocal = "/tmp/$i.epub",
                    status = statusAtivos[i % statusAtivos.size],
                )
            }
            QueueManager.replaceAll(esperados)
            val json = QueueManager.toJson()
            val restaurados = QueueManager.itemsFromJson(json)

            assertEquals(qtd, QueueManager.items.size)
            assertEquals(esperados.map { it.id }, QueueManager.items.map { it.id })
            assertEquals(esperados.map { it.id }, restaurados.map { it.id })
        }
    }

    @Test
    fun misturaReordenadaComPausadoPrimeiroPreservaAtivosEUltimosDeHistoricoNaOrdem() {
        val lista = mutableListOf(
            QueueItem(id = "pausado-0", nome = "0.epub", caminhoLocal = "/tmp/0.epub", status = QueueStatus.PAUSADO),
        )
        for (i in 0 until 55) {
            val status = if (i % 2 == 0) QueueStatus.CONCLUIDO else QueueStatus.ERRO
            lista.add(QueueItem(id = "hist-$i", nome = "h$i.epub", caminhoLocal = "/tmp/h$i.epub", status = status))
        }
        lista.add(
            QueueItem(id = "pend-fim", nome = "p.epub", caminhoLocal = "/tmp/p.epub", status = QueueStatus.PENDENTE)
        )

        val primeiraPassagem = itensParaPersistir(lista, { isItemHistoricoFila(it.status) })
        val segundaPassagem = itensParaPersistir(primeiraPassagem, { isItemHistoricoFila(it.status) })
        assertEquals(primeiraPassagem.map { it.id }, segundaPassagem.map { it.id })

        QueueManager.replaceAll(lista)
        val json = QueueManager.toJson()
        QueueManager.items.clear()
        QueueManager.carregarJson(json)

        val idsEsperados = listOf("pausado-0") + (7 until 55).map { "hist-$it" } + listOf("pend-fim")
        assertEquals(50, QueueManager.items.size)
        assertEquals(idsEsperados, QueueManager.items.map { it.id })
        assertEquals(QueueStatus.PAUSADO, QueueManager.items.first().status)
        assertEquals(QueueStatus.PENDENTE, QueueManager.items.last().status)
    }

    @Test
    fun capturaIsolaTodosOsCamposMutaveisEOrdemMesmoComEscritorSuspenso() = runTest {
        val prefs = PrefsEmMemoria()
        val primeiro = QueueItem(
            id = "id-1", nome = "um.epub", caminhoLocal = "/tmp/1.epub",
            status = QueueStatus.PROCESSANDO, erro = "aviso-inicial", motor = "edge",
            progressoPct = 25, criadoEmMillis = 100L, iniciadoEmMillis = 200L,
            finalizadoEmMillis = null, caminhoSaida = "/tmp/out-1.mp3", runToken = "token-1",
        )
        val segundo = QueueItem(
            id = "id-2", nome = "dois.epub", caminhoLocal = "/tmp/2.epub",
            status = QueueStatus.PAUSADO, erro = null, motor = "kokoro",
            progressoPct = 60, criadoEmMillis = 300L, iniciadoEmMillis = 400L,
            finalizadoEmMillis = 500L, caminhoSaida = "/tmp/out-2.mp3", runToken = "token-2",
        )
        val esperados = listOf(primeiro.copy(), segundo.copy())
        QueueManager.items.addAll(listOf(primeiro, segundo))

        val barreira = CompletableDeferred<Unit>()
        val captura = QueueManager.salvarCaptura(prefs)
        assertTrue(QueueManager.capturarEstado().geracao > captura.geracao)
        val escritor = async {
            barreira.await()
            captura
        }

        // Muta todos os campos mutáveis e a ordem após a captura, com escritor suspenso.
        primeiro.apply {
            status = QueueStatus.ERRO
            erro = "falha-apos-captura"
            motor = "gemini"
            progressoPct = 99
            iniciadoEmMillis = 999L
            finalizadoEmMillis = 1000L
            caminhoSaida = "/tmp/alterado.mp3"
            runToken = "token-novo"
        }
        QueueManager.mover(0, 1)
        QueueManager.adicionar("tres.epub", "/tmp/3.epub", "piper")

        barreira.complete(Unit)
        val resultado = escritor.await()

        assertEquals(esperados, resultado.itens)
        val jsonSalvo = prefs.getString(QueueManager.PREF_KEY, null)
        assertEquals(resultado.json, jsonSalvo)
        val restaurados = QueueManager.itemsFromJson(jsonSalvo)
        assertEquals(listOf("id-1", "id-2"), restaurados.map { it.id })
        assertEquals("aviso-inicial", restaurados[0].erro)
        assertEquals("edge", restaurados[0].motor)
        assertEquals(25, restaurados[0].progressoPct)
        assertEquals("/tmp/out-1.mp3", restaurados[0].caminhoSaida)
        assertEquals(QueueStatus.PAUSADO, restaurados[1].status)
    }

    @Test
    fun capturaAplicaPoliticaDePersistenciaMantendoAtivosEUltimosCinquentaDeHistorico() {
        val lista = mutableListOf(
            QueueItem(id = "ativo-0", nome = "a0.epub", caminhoLocal = "/tmp/a0.epub", status = QueueStatus.PAUSADO),
        )
        for (i in 0 until 55) {
            val status = if (i % 2 == 0) QueueStatus.CONCLUIDO else QueueStatus.ERRO
            lista.add(QueueItem(id = "hist-$i", nome = "h$i.epub", caminhoLocal = "/tmp/h$i.epub", status = status))
        }
        QueueManager.items.addAll(lista)

        val captura = QueueManager.capturarEstado()
        val idsEsperados = listOf("ativo-0") + (6 until 55).map { "hist-$it" }
        assertEquals(50, captura.itens.size)
        assertEquals(idsEsperados, captura.itens.map { it.id })
        assertEquals(idsEsperados, QueueManager.itemsFromJson(captura.json).map { it.id })
    }
}
