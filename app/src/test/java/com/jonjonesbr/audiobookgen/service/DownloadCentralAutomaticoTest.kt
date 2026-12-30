package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.EstadoDownload
import com.jonjonesbr.audiobookgen.domain.PoliticaDownloadSilencioso
import com.jonjonesbr.audiobookgen.ui.LeitorTesteApplication
import com.jonjonesbr.audiobookgen.util.ProgressoDownload
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Espera máxima por um evento do download (só para não travar o teste se algo falhar). */
private const val TEMPO_LIMITE_MS = 5_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class DownloadCentralAutomaticoTest {

    private lateinit var ctx: Context
    private lateinit var listarOriginal: suspend (Context) -> Set<String>
    private lateinit var existeOriginal: suspend (Context, String) -> Boolean
    private val idsCriados = ArrayList<String>()

    @Before
    fun preparar() {
        ctx = ApplicationProvider.getApplicationContext<Application>()
        listarOriginal = DownloadCentral.listarChavesBiblioteca
        existeOriginal = DownloadCentral.livroExistePorChave
        // Sem biblioteca real: o livro não está pronto, então o download fica "baixando" até ser cancelado.
        DownloadCentral.listarChavesBiblioteca = { emptySet() }
        DownloadCentral.livroExistePorChave = { _, _ -> false }
        DownloadCentral.livrosEmDownload.clear()
        idsCriados.clear()
        AppPrefs(ctx).downloadOfflineSilenciosoIniciado = false
        AppPrefs(ctx).downloadOfflineSilenciosoPendente = false
    }

    @After
    fun limpar() {
        DownloadCentral.pausarTodosDoSistema(ctx)
        DownloadCentral.listarChavesBiblioteca = listarOriginal
        DownloadCentral.livroExistePorChave = existeOriginal
        DownloadCentral.livrosEmDownload.clear()
        for (id in idsCriados) {
            DownloadCentral.definirEstadoParaTeste(id, null)
        }
        DownloadCentral.definirEstadoParaTeste(PoliticaDownloadSilencioso.PACOTE_RECOMENDADO, null)
        AppPrefs(ctx).downloadOfflineSilenciosoIniciado = false
        AppPrefs(ctx).downloadOfflineSilenciosoPendente = false
    }

    private fun registrarLivro(
        chave: String,
        download: suspend (Context, ProgressoDownload) -> Unit = { _, _ -> awaitCancellation() }
    ): String {
        val id = "livro-$chave"
        idsCriados.add(id)
        DownloadCentral.livrosEmDownload[id] = ItemBaixavel(
            id = id,
            nome = "Livro $chave",
            grupo = GrupoDownload.LIVROS,
            tamanhoMb = 1,
            isPronto = { false },
            ocupadoBytes = { 0L },
            download = download,
            apagar = { },
            chaveOrigem = chave
        )
        return id
    }

    private fun estadoDe(id: String) = DownloadCentral.andamento.value[id]?.estado

    @Test
    fun automaticoEhPausadoPelaRedeTarifadaESemRedeTarifadaFica() {
        val id = registrarLivro("auto-1")

        DownloadCentral.enfileirarAutomatico(ctx, id)
        assertTrue(DownloadCentral.ehAutomatico(id))

        DownloadCentral.aoMudarRede(ctx, tarifada = false)
        assertTrue(DownloadCentral.ehAutomatico(id))

        DownloadCentral.aoMudarRede(ctx, tarifada = true)
        assertFalse(DownloadCentral.ehAutomatico(id))
        assertEquals(EstadoDownload.NAO_BAIXADO, DownloadCentral.andamento.value[id]?.estado)
    }

    @Test
    fun pedidoDaPessoaTiraAMarcaEMesmoBaixandoNaoViraAutomatico() {
        val automatico = registrarLivro("auto-2")
        val daPessoa = registrarLivro("pessoa-2")

        DownloadCentral.enfileirar(ctx, listOf(daPessoa))
        DownloadCentral.enfileirarAutomatico(ctx, daPessoa)
        assertFalse(DownloadCentral.ehAutomatico(daPessoa))

        DownloadCentral.enfileirarAutomatico(ctx, automatico)
        assertTrue(DownloadCentral.ehAutomatico(automatico))
        DownloadCentral.enfileirar(ctx, listOf(automatico))
        assertFalse(DownloadCentral.ehAutomatico(automatico))
    }

    @Test
    fun pausaDaPessoaLimpaAPendenciaDoRecomendado() {
        val prefs = AppPrefs(ctx)
        prefs.downloadOfflineSilenciosoPendente = true
        DownloadCentral.definirEstadoParaTeste(
            PoliticaDownloadSilencioso.PACOTE_RECOMENDADO,
            AndamentoDownload(EstadoDownload.NA_FILA)
        )

        DownloadCentral.pausar(ctx, PoliticaDownloadSilencioso.PACOTE_RECOMENDADO)

        assertTrue(prefs.downloadOfflineSilenciosoIniciado)
        assertFalse(prefs.downloadOfflineSilenciosoPendente)
    }

    @Test
    fun pausaDoSistemaMantemAPendenciaDoRecomendado() {
        val prefs = AppPrefs(ctx)
        prefs.downloadOfflineSilenciosoPendente = true
        DownloadCentral.definirEstadoParaTeste(
            PoliticaDownloadSilencioso.PACOTE_RECOMENDADO,
            AndamentoDownload(EstadoDownload.BAIXANDO, bytes = 5L, total = 10L)
        )

        DownloadCentral.pausarTodosDoSistema(ctx)

        assertEquals(
            EstadoDownload.PAUSADO,
            DownloadCentral.andamento.value[PoliticaDownloadSilencioso.PACOTE_RECOMENDADO]?.estado
        )
        assertFalse(prefs.downloadOfflineSilenciosoIniciado)
        assertTrue(prefs.downloadOfflineSilenciosoPendente)
    }

    @Test
    fun reenfileirarEsperaOJobAntigoSairEPausaCancelaOSegundo() = runBlocking {
        val chamadas = AtomicInteger(0)
        val iniciaram = Channel<Int>(Channel.UNLIMITED)
        val sairam = Channel<Int>(Channel.UNLIMITED)
        val liberar = CompletableDeferred<Unit>()
        val id = registrarLivro("corrida-1") { _, _ ->
            val n = chamadas.incrementAndGet()
            iniciaram.send(n)
            try {
                awaitCancellation()
            } finally {
                // O primeiro download segura o cancelamento até o teste liberar: simula o .part ainda em uso.
                withContext(NonCancellable) {
                    if (n == 1) liberar.await()
                    sairam.send(n)
                }
            }
        }
        try {
            DownloadCentral.enfileirarAutomatico(ctx, id)
            withTimeout(TEMPO_LIMITE_MS) { assertEquals(1, iniciaram.receive()) }

            DownloadCentral.pausar(ctx, id)
            DownloadCentral.enfileirarAutomatico(ctx, id)
            // O job antigo ainda não saiu: o segundo não pode ter começado nem ter sido criado.
            assertEquals(EstadoDownload.NA_FILA, estadoDe(id))
            assertEquals(1, chamadas.get())
            assertTrue(DownloadCentral.ehAutomatico(id))

            liberar.complete(Unit)
            withTimeout(TEMPO_LIMITE_MS) {
                assertEquals(1, sairam.receive())
                assertEquals(2, iniciaram.receive())
            }
            assertEquals(EstadoDownload.BAIXANDO, estadoDe(id))
            assertTrue(DownloadCentral.ehAutomatico(id))

            DownloadCentral.pausar(ctx, id)
            withTimeout(TEMPO_LIMITE_MS) { assertEquals(2, sairam.receive()) }
            assertEquals(EstadoDownload.NAO_BAIXADO, estadoDe(id))
        } finally {
            liberar.complete(Unit)
        }
    }

    @Test
    fun aoMudarRedeTarifadaNaoPausaPacoteQueAPessoaAssumiu() = runBlocking {
        val id = registrarLivro("assumido-1")

        DownloadCentral.enfileirarAutomatico(ctx, id)
        DownloadCentral.enfileirar(ctx, listOf(id))
        assertFalse(DownloadCentral.ehAutomatico(id))

        DownloadCentral.aoMudarRede(ctx, tarifada = true)

        assertFalse(DownloadCentral.ehAutomatico(id))
        assertEquals(EstadoDownload.BAIXANDO, estadoDe(id))
    }

    @Test
    fun prontoLimpaAPendenciaEMarcaComoIniciado() = runBlocking {
        val prefs = AppPrefs(ctx)
        prefs.downloadOfflineSilenciosoPendente = true
        val recomendado = ItemBaixavel(
            id = PoliticaDownloadSilencioso.PACOTE_RECOMENDADO,
            nome = "Phonon 40M",
            grupo = GrupoDownload.MOTORES,
            tamanhoMb = 40,
            isPronto = { true },
            ocupadoBytes = { 0L },
            download = { _, _ -> },
            apagar = { }
        )

        DownloadCentral.executar(ctx, recomendado) { _, _ -> }

        assertEquals(
            EstadoDownload.PRONTO,
            DownloadCentral.andamento.value[PoliticaDownloadSilencioso.PACOTE_RECOMENDADO]?.estado
        )
        assertTrue(prefs.downloadOfflineSilenciosoIniciado)
        assertFalse(prefs.downloadOfflineSilenciosoPendente)
    }
}
