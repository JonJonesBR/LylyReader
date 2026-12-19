package com.jonjonesbr.audiobookgen.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Gravador compartilhado por processo para serializar substituições da fila no Room.
 * Usa um único Mutex e geração crescente; só avança a geração confirmada após sucesso do DAO.
 */
internal class GravadorDaFila(
    private val escopo: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val trava = Any()
    private val mutex = Mutex()
    private var geracaoPedida = 0L
    private var geracaoGravada = 0L
    private var versaoMutacao = 0L

    private val _ultimaFalha = MutableStateFlow<Throwable?>(null)
    val ultimaFalha: StateFlow<Throwable?> = _ultimaFalha.asStateFlow()

    fun novaGeracao(): Long = synchronized(trava) {
        versaoMutacao++
        ++geracaoPedida
    }

    fun geracaoAtual(): Long = synchronized(trava) { geracaoPedida }

    fun geracaoConfirmada(): Long = synchronized(trava) { geracaoGravada }

    fun versaoMutacaoAtual(): Long = synchronized(trava) { versaoMutacao }

    fun registrarMutacao() {
        synchronized(trava) { versaoMutacao++ }
    }

    /**
     * Grava [itens] se nenhuma geração >= [geracao] já tiver sido confirmada com sucesso no DAO.
     * Só avança [geracaoGravada] após sucesso de [persistir]. Propaga cancelamento e exceções.
     */
    suspend fun gravar(
        geracao: Long,
        itens: List<QueueItem>,
        persistir: suspend (List<QueueItem>) -> Unit,
    ): Boolean = mutex.withLock {
        val confirmada = synchronized(trava) { geracaoGravada }
        if (geracao <= confirmada) return@withLock false
        persistir(itens)
        synchronized(trava) {
            if (geracao > geracaoGravada) geracaoGravada = geracao
        }
        _ultimaFalha.value = null
        true
    }

    /**
     * Adaptador assíncrono para a UI: agenda a gravação no escopo do processo,
     * propaga cancelamento e sinaliza falhas em [ultimaFalha] e em [aoFalhar].
     */
    fun gravarAssincrono(
        geracao: Long,
        itens: List<QueueItem>,
        persistir: suspend (List<QueueItem>) -> Unit,
        aoFalhar: ((Throwable) -> Unit)? = null,
    ): Job = escopo.launch {
        try {
            gravar(geracao, itens, persistir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ultimaFalha.value = e
            runCatching { Log.w(TAG, "Falha ao gravar fila no banco: ${e.message}", e) }
            aoFalhar?.invoke(e)
        }
    }

    /** Normaliza ou migra uma leitura só se nenhuma gravação mais nova já tiver sido confirmada. */
    suspend fun normalizarLeitura(
        geracaoLeitura: Long,
        itens: List<QueueItem>,
        persistir: suspend (List<QueueItem>) -> Unit,
    ): Boolean = mutex.withLock {
        val confirmada = synchronized(trava) { geracaoGravada }
        if (confirmada > geracaoLeitura) return@withLock false
        persistir(itens)
        true
    }

    companion object {
        private const val TAG = "GravadorDaFila"
        val compartilhado = GravadorDaFila()
    }
}
