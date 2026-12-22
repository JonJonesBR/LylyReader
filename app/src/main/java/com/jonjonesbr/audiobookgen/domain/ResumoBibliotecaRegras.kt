package com.jonjonesbr.audiobookgen.domain

/** Números do resumo da aba Audiobooks: a biblioteca inteira, sem o filtro da busca. */
data class ResumoBiblioteca(
    val total: Int,
    val duracaoMs: Long,
    val concluidos: Int
) {
    /** "ouvidos até o fim" só entra no resumo quando há algum concluído. */
    val mostrarConcluidos: Boolean get() = concluidos > 0
}

object ResumoBibliotecaRegras {

    /**
     * Soma a duração e conta os concluídos. Concluído é quem chega a [limiteConcluido] por cento
     * ouvidos (o mesmo limite usado pela ordem "não concluídos primeiro").
     */
    fun <T> calcular(
        itens: List<T>,
        duracaoMs: (T) -> Long,
        progressoPct: (T) -> Int,
        limiteConcluido: Int
    ): ResumoBiblioteca = ResumoBiblioteca(
        total = itens.size,
        duracaoMs = itens.sumOf { duracaoMs(it) },
        concluidos = itens.count { progressoPct(it) >= limiteConcluido }
    )
}

/** Posição e duração do audiobook pronto, em milissegundos (salva pelo player ou ao vivo). */
data class PosicaoDoAudio(val posicaoMs: Long, val duracaoMs: Long)

/** Campos opcionais do cartão "Continuar" com audiobook pronto; o que for desconhecido fica null. */
data class RetomadaDoAudio(
    val capitulo: Int? = null,
    val totalCapitulos: Int = 0,
    val horas: Long? = null,
    val minutos: Long? = null,
    val concluido: Boolean = false
)

object RetomadaDoAudioRegras {
    private const val MS_POR_MINUTO = 60_000L
    private const val MINUTOS_POR_HORA = 60L

    /**
     * Restante do arquivo a 1×. A posição [viva] (mesmo arquivo no player) vale mais que a [salva], menos logo após
     * o fim (ver [zerouNoFim]).
     * [iniciosMs] são os inícios dos capítulos gravados na conversão.
     */
    fun calcular(
        salva: PosicaoDoAudio?,
        viva: PosicaoDoAudio?,
        tocando: Boolean,
        iniciosMs: List<Long>
    ): RetomadaDoAudio {
        val base = viva?.takeIf { it.duracaoMs > 0 && !zerouNoFim(salva, it, tocando) } ?: salva
        val valida = base?.takeIf { it.duracaoMs > 0 && it.posicaoMs >= 0 }
        return valida?.let { doRestante(it, iniciosMs) } ?: RetomadaDoAudio()
    }

    /** Logo após o fim o player volta ao zero parado, e a [salva] marca o arquivo inteiro. */
    fun zerouNoFim(salva: PosicaoDoAudio?, viva: PosicaoDoAudio, tocando: Boolean): Boolean =
        !tocando && viva.posicaoMs == 0L &&
            salva != null && salva.duracaoMs > 0 && salva.posicaoMs >= salva.duracaoMs

    private fun doRestante(base: PosicaoDoAudio, iniciosMs: List<Long>): RetomadaDoAudio {
        val restante = (base.duracaoMs - base.posicaoMs).coerceAtLeast(0L)
        val minutos = (restante / MS_POR_MINUTO).coerceAtLeast(1L)
        val capitulo = iniciosMs.indexOfLast { it <= base.posicaoMs } + 1
        return if (restante == 0L) {
            RetomadaDoAudio(concluido = true)
        } else {
            RetomadaDoAudio(
                capitulo = capitulo.takeIf { it > 0 && iniciosMs.size > 1 },
                totalCapitulos = iniciosMs.size,
                horas = minutos / MINUTOS_POR_HORA,
                minutos = minutos % MINUTOS_POR_HORA
            )
        }
    }
}
