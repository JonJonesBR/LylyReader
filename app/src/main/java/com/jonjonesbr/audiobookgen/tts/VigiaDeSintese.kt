package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.os.Process
import android.util.Log
import com.jonjonesbr.audiobookgen.LylyApplication
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val LIMITE_MINUTOS = 10L
private val relogio = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

/** Uma ficha por chamada, inclusive quando o Sherpa executa duas em paralelo. */
internal class PrazoDeSintese {
    private val emCurso = AtomicBoolean(true)
    fun terminar() = emCurso.set(false)
    fun vencer(): Boolean = emCurso.compareAndSet(true, false)
}

internal fun processoDeVoz(pacote: String, processo: String): Boolean =
    processo.startsWith("$pacote:") && processo.substringAfter(':') in
        setOf(
            "pocket", "paradee", "phonon", "moss", "zonos", "pokka", "neutts",
            "tinyvoca", "kitten", "supertonic", "sherpa",
        )

/**
 * Cancelar a corrotina do cliente não interrompe Binder síncrono. Se a chamada nativa
 * travar, apenas o próprio serviço isolado pode encerrar seu processo. O cliente já
 * trata DeadObjectException e refaz a conexão no próximo pedido.
 */
internal fun vigiarSintese(service: Service): () -> Unit {
    val prazo = PrazoDeSintese()
    val alarme = relogio.schedule({
        val app = service.application as? LylyApplication
        if (app != null && processoDeVoz(app.packageName, app.currentProcessName()) && prazo.vencer()) {
            Log.e("VigiaDeSintese", "Síntese excedeu $LIMITE_MINUTOS minutos no processo de voz")
            Process.killProcess(Process.myPid())
        }
    }, LIMITE_MINUTOS, TimeUnit.MINUTES)
    return {
        prazo.terminar()
        alarme.cancel(false)
        Unit
    }
}
