package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.content.ServiceConnection
import android.util.Log
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val TAG_VINCULO = "VinculoOcioso"
internal const val OCIOSIDADE_VINCULO_MINUTOS = 4L

private val agendadorVinculo = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

/** Contrato comum dos clientes de processos isolados de síntese para soltar vínculos ociosos. */
internal interface ClienteDeProcessoIsolado {
    /** Desconecta o processo isolado se não houver nenhuma síntese em andamento. */
    fun desconectarSeOcioso(appContext: Context)
}

/**
 * Gerencia o vínculo (`bindService`) de um cliente de processo isolado:
 * - enquanto houver síntese ativa (`emUso > 0`), o vínculo nunca é solto;
 * - após [atrasoMinutos] sem uso, extrai a conexão sob trava e desfaz o vínculo fora dela;
 * - [desconectarAgoraSeOcioso] libera imediatamente ao trocar de motor ou sob pressão de memória.
 */
internal class VinculoOcioso(
    private val nomeProcesso: String,
    private val extrairConexao: () -> ServiceConnection?,
    private val atrasoMinutos: Long = OCIOSIDADE_VINCULO_MINUTOS,
    private val agendarTarefa: (Runnable, Long, TimeUnit) -> ScheduledFuture<*> = { tarefa, atraso, unidade ->
        agendadorVinculo.schedule(tarefa, atraso, unidade)
    },
    private val desvincular: (Context, ServiceConnection) -> Unit = { ctx, conn ->
        Log.i(TAG_VINCULO, "Desconectando processo $nomeProcesso ocioso para devolver RAM")
        runCatching { ctx.unbindService(conn) }
            .onFailure { err -> Log.w(TAG_VINCULO, "unbind $nomeProcesso falhou: ${err.message}") }
    }
) {
    private var emUso = 0
    private var geracao = 0L
    private var pendente: ScheduledFuture<*>? = null

    @Synchronized
    fun iniciar() {
        pendente?.cancel(false)
        pendente = null
        geracao++
        emUso++
    }

    @Synchronized
    fun terminar(appContext: Context) {
        if (emUso > 0) emUso--
        if (emUso == 0) agendar(appContext.applicationContext ?: appContext)
    }

    /** Solta o vínculo imediatamente se não houver síntese ativa. Devolve true se desvinculou algo. */
    fun desconectarAgoraSeOcioso(appContext: Context): Boolean {
        val conexao = synchronized(this) {
            if (emUso > 0) {
                null
            } else {
                pendente?.cancel(false)
                pendente = null
                geracao++
                extrairConexao()
            }
        }
        if (conexao != null) {
            desvincular(appContext.applicationContext ?: appContext, conexao)
        }
        return conexao != null
    }

    private fun agendar(appContext: Context) {
        pendente?.cancel(false)
        val ficha = ++geracao
        pendente = agendarTarefa({
            val conexao = synchronized(this) {
                if (geracao != ficha || emUso > 0) {
                    null
                } else {
                    pendente = null
                    extrairConexao()
                }
            }
            if (conexao != null) {
                desvincular(appContext, conexao)
            }
        }, atrasoMinutos, TimeUnit.MINUTES)
    }
}

/** Coordena a desconexão dos processos TTS isolados na troca de motor e sob pressão de memória. */
internal object ProcessosDeSintese {
    private val clientes: List<ClienteDeProcessoIsolado> = listOf(
        SupertonicProcessClient,
        SherpaProcessClient,
        PocketProcessClient,
        ParadeeProcessClient,
        TinyVocaProcessClient,
        PhononProcessClient,
        MossProcessClient,
        ZonosProcessClient,
        PokkaProcessClient,
        NeuTtsProcessClient,
        KittenProcessClient
    )

    /** Ao iniciar síntese em [ativo], solta os vínculos dos outros motores que já estejam ociosos. */
    fun aoAtivar(ativo: ClienteDeProcessoIsolado, appContext: Context) {
        desconectarOciosos(clientes, appContext, exceto = ativo)
    }

    /** Em onTrimMemory/onLowMemory, solta o vínculo de todo processo TTS isolado ocioso. */
    fun desconectarTodosOciosos(appContext: Context) {
        desconectarOciosos(clientes, appContext, exceto = null)
    }

    internal fun desconectarOciosos(
        alvos: List<ClienteDeProcessoIsolado>,
        appContext: Context,
        exceto: ClienteDeProcessoIsolado? = null
    ) {
        for (cliente in alvos) {
            if (cliente !== exceto) cliente.desconectarSeOcioso(appContext)
        }
    }
}
