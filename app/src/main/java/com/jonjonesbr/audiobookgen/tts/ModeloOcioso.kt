package com.jonjonesbr.audiobookgen.tts

import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val OCIOSIDADE_MINUTOS = 3L
private val limpeza = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

/** A liberação nativa ocorre fora da UI e nunca se sobrepõe a uma síntese. */
internal class ModeloOcioso(
    private val agendarTarefa: (Runnable, Long, TimeUnit) -> ScheduledFuture<*> = { tarefa, atraso, unidade ->
        limpeza.schedule(tarefa, atraso, unidade)
    },
    private val liberar: () -> Unit
) {
    private var emUso = 0
    private var geracao = 0L
    private var encerrado = false
    private var pendente: ScheduledFuture<*>? = null

    @Synchronized
    fun iniciar() {
        encerrado = false
        pendente?.cancel(false)
        geracao++
        emUso++
    }

    @Synchronized
    fun terminar() {
        emUso--
        if (emUso == 0) agendar()
    }

    @Synchronized
    fun liberarAgoraSeOcioso() {
        if (emUso == 0 && pendente != null) agendar(imediato = true)
    }

    @Synchronized
    fun encerrar() {
        encerrado = true
        if (emUso == 0 && pendente != null) agendar(imediato = true)
    }

    private fun agendar(imediato: Boolean = encerrado) {
        pendente?.cancel(false)
        val ficha = ++geracao
        pendente = agendarTarefa({
            synchronized(this) {
                if (geracao == ficha && emUso == 0) {
                    pendente = null
                    liberar()
                }
            }
        }, if (imediato) 0L else OCIOSIDADE_MINUTOS, TimeUnit.MINUTES)
    }
}
