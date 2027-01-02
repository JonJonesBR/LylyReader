package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

/** Prazo padrão para liberar modelos nativos ociosos nos processos isolados (2 minutos). */
internal const val OCIOSIDADE_MODELO_MS = 120_000L

/** Prazo reduzido após pré-aquecimento de modelos pesados (30 s) para não reter RAM sem reprodução. */
internal const val OCIOSIDADE_PRE_AQUECIMENTO_MS = 30_000L

private val handlerPrincipal: Handler by lazy { Handler(Looper.getMainLooper()) }

/**
 * Informa se o nível de memória do Android justifica descarregar um modelo TTS ocioso.
 * Ignora `TRIM_MEMORY_RUNNING_MODERATE` e reage a partir de `TRIM_MEMORY_RUNNING_LOW` (mesmo
 * limiar de [com.jonjonesbr.audiobookgen.aliviarMemoriaSobPressao]).
 */
@Suppress("DEPRECATION")
internal fun deveLiberarModeloSobPressao(nivel: Int): Boolean =
    nivel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW

/**
 * Libera o motor ocioso sem nunca esperar a trava: roda na main thread do serviço, e esperar uma
 * síntese longa ali arrisca um ANR. Se houver síntese em andamento ou a trava estiver ocupada, não
 * libera nada e devolve false; o fim dessa síntese reagenda a liberação.
 */
internal inline fun ReentrantLock.liberarSeLivre(emUso: AtomicInteger, liberar: () -> Unit): Boolean {
    if (emUso.get() > 0 || !tryLock()) return false
    return try {
        // Uma síntese pode ter começado entre a primeira checagem e o tryLock: aí o motor fica.
        val livre = emUso.get() == 0
        if (livre) liberar()
        livre
    } finally {
        unlock()
    }
}

/**
 * Coordena a liberação de um motor nativo tanto após ociosidade quanto sob pressão de memória
 * (`onTrimMemory`/`onLowMemory`), sem bloquear a main thread nem interromper sínteses ativas.
 */
internal class AlivioOciosoDeMotor(
    private val trava: ReentrantLock,
    private val emUso: AtomicInteger,
    private val atrasoMs: Long = OCIOSIDADE_MODELO_MS,
    private val agendarNaMain: (Runnable, Long) -> Unit = { tarefa, atraso ->
        handlerPrincipal.postDelayed(tarefa, atraso)
    },
    private val cancelarNaMain: (Runnable) -> Unit = { tarefa ->
        handlerPrincipal.removeCallbacks(tarefa)
    },
    private val liberar: () -> Unit,
) {
    private var pendente: Runnable? = null

    fun cancelar() {
        val antigo = synchronized(this) {
            pendente.also { pendente = null }
        }
        antigo?.let(cancelarNaMain)
    }

    fun agendar(atrasoOverrideMs: Long = atrasoMs) {
        lateinit var tarefa: Runnable
        tarefa = Runnable {
            trava.liberarSeLivre(emUso) {
                liberar()
                synchronized(this) {
                    if (pendente === tarefa) pendente = null
                }
            }
        }
        val antigo = synchronized(this) {
            pendente.also { pendente = tarefa }
        }
        antigo?.let(cancelarNaMain)
        agendarNaMain(tarefa, atrasoOverrideMs)
    }

    fun liberarSeOciosoAgora(): Boolean {
        val liberou = trava.liberarSeLivre(emUso) {
            liberar()
        }
        if (liberou) cancelar()
        return liberou
    }

    fun aoTrimMemory(nivel: Int): Boolean =
        if (deveLiberarModeloSobPressao(nivel)) liberarSeOciosoAgora() else false
}
