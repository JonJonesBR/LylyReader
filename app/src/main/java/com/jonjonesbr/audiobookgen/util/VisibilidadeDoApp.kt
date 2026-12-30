package com.jonjonesbr.audiobookgen.util

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Diz se alguma tela do app está visível (activity iniciada e ainda não parada).
 * Usado pela conversão para decidir se pode entrar em primeiro plano no Android 12+
 * e pelos players para desacelerar ticks em segundo plano.
 */
object VisibilidadeDoApp {

    private val activitiesIniciadas = AtomicInteger(0)
    private val monitoradoFlag = AtomicBoolean(false)
    private val _visivel = MutableStateFlow(false)

    /** true enquanto houver ao menos uma activity iniciada. */
    val appVisivel: Boolean
        get() = activitiesIniciadas.get() > 0

    /** Fluxo reativo de visibilidade para acordar loops em segundo plano assim que o app volta à tela. */
    val visivel: StateFlow<Boolean> = _visivel.asStateFlow()

    /** true depois de [registrar] ser chamado na Application (falso em testes sem LylyApplication). */
    val monitorado: Boolean
        get() = monitoradoFlag.get()

    /** Instante (ms) da última vez em que uma activity iniciou ou parou; 0 se nunca. Reinicia o orçamento de primeiro plano. */
    @Volatile
    var ultimaVisivelMs: Long = 0L
        private set

    /** Registra os callbacks de ciclo de vida da [app]. Chamar uma vez no `onCreate` da Application. */
    fun registrar(app: Application) {
        monitoradoFlag.set(true)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                val novo = activitiesIniciadas.incrementAndGet()
                _visivel.value = novo > 0
                ultimaVisivelMs = System.currentTimeMillis()
            }

            override fun onActivityStopped(activity: Activity) {
                val novo = activitiesIniciadas.updateAndGet { if (it > 0) it - 1 else 0 }
                _visivel.value = novo > 0
                ultimaVisivelMs = System.currentTimeMillis()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    internal fun resetarParaTeste() {
        activitiesIniciadas.set(0)
        monitoradoFlag.set(false)
        _visivel.value = false
        ultimaVisivelMs = 0L
    }
}
