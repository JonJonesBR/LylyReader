package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.util.proximoPresetSonecaMin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val MS_POR_MINUTO = 60_000L

/** Origem do timer no audiolivro. Antes do primeiro READY, aguarda a posição real de retomada. */
internal class SonecaAudio(
    private val prefs: AppPrefs,
    private val estado: () -> PlayerState,
    private val posicaoPronta: () -> Long?,
) {
    private var pendente: String? = null

    fun observar(scope: CoroutineScope, atualizar: () -> Unit, volume: (Float) -> Unit, pausar: () -> Unit) {
        scope.launch {
            SleepTimerManager.remainingMs.collect { if (estado().isVisible) atualizar() }
        }
        scope.launch {
            SleepTimerManager.volumeFactor.collect { volume(it) }
        }
        scope.launch {
            SleepTimerManager.finished.collect { if (estado().isPlaying) pausar() }
        }
    }

    fun guardarInicio() {
        val atual = estado()
        if (atual.caminho.isBlank()) return
        SleepTimerManager.registrarInicio(atual.caminho, guiada = false) {
            val posicao = posicaoPronta()
            pendente = if (posicao == null) atual.caminho else null
            if (posicao != null) prefs.salvarInicioSonecaAudio(atual.caminho, posicao)
        }
    }

    fun aoFicarPronto(caminho: String, posicao: Int) {
        if (pendente == caminho && SleepTimerManager.isActive) {
            prefs.salvarInicioSonecaAudio(caminho, posicao.toLong())
        }
        pendente = null
    }

    fun aoTrocarFaixa(caminho: String?) {
        if (pendente != caminho) pendente = null
    }

    fun inicio(): Long? = estado().let { prefs.inicioSonecaAudio(it.caminho, it.duration) }

    fun alternarPreset() {
        val proximo = proximoPresetSonecaMin(SleepTimerManager.armedMinutes.value)
        if (proximo <= 0) {
            SleepTimerManager.cancel()
        } else {
            guardarInicio()
            SleepTimerManager.start(proximo * MS_POR_MINUTO)
        }
    }
}
