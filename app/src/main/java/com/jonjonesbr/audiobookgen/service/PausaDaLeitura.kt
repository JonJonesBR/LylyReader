package com.jonjonesbr.audiobookgen.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Publica progresso e estado do player juntos para o laço de síntese. */
internal class PausaDaLeitura {
    private data class Pausa(val progresso: Float, val comAudio: Boolean)

    private val atual = MutableStateFlow<Pausa?>(null)
    val ativa: Boolean get() = atual.value != null
    val progresso: Float? get() = atual.value?.progresso

    // Uma segunda pausa (soneca, fone ou foco) não deve consultar o player já parado.
    fun pausar(progresso: Float, tocando: () -> Boolean): Boolean {
        if (ativa) return false
        atual.value = Pausa(progresso, tocando())
        return true
    }

    /** Sem áudio durante a síntese, o player ainda contém o trecho anterior. */
    fun retomarPlayer(): Boolean {
        val retomar = atual.value?.comAudio ?: true
        limpar()
        return retomar
    }

    suspend fun aguardarRetomada() {
        if (ativa) atual.first { it == null }
    }

    fun limpar() {
        atual.value = null
    }
}
