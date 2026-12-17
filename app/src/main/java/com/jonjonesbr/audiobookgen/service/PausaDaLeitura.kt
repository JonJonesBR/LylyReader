package com.jonjonesbr.audiobookgen.service

/** Publica progresso e estado do player juntos para o laço de síntese. */
internal class PausaDaLeitura {
    private data class Pausa(val progresso: Float, val comAudio: Boolean)

    @Volatile private var atual: Pausa? = null
    val ativa: Boolean get() = atual != null
    val progresso: Float? get() = atual?.progresso

    // Uma segunda pausa (soneca, fone ou foco) não deve consultar o player já parado.
    fun pausar(progresso: Float, tocando: () -> Boolean): Boolean {
        if (ativa) return false
        atual = Pausa(progresso, tocando())
        return true
    }

    /** Sem áudio durante a síntese, o player ainda contém o trecho anterior. */
    fun retomarPlayer(): Boolean {
        val retomar = atual?.comAudio ?: true
        limpar()
        return retomar
    }

    fun limpar() {
        atual = null
    }
}
