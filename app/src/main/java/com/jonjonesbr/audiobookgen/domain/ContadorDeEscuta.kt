package com.jonjonesbr.audiobookgen.domain

private const val MS_POR_MINUTO = 60_000L

/**
 * Opção "Registrar estatísticas": se está [ligado] e quando mudou pela última vez ([mudouEmMs], 0 se nunca).
 * Tempo anterior a uma mudança não pode ser gravado depois dela.
 */
data class RegistroDeEstatisticas(val ligado: Boolean = true, val mudouEmMs: Long = 0L) {

    /** De onde contar um intervalo visível de [desdeMs] a [agoraMs]; 0 quando nada deve ser contado. */
    fun inicioContavel(desdeMs: Long, agoraMs: Long): Long = when {
        !ligado || desdeMs <= 0L -> 0L
        mudouEmMs in desdeMs..agoraMs -> mudouEmMs
        else -> desdeMs
    }
}

/**
 * Acumula o tempo de escuta tick a tick e devolve os minutos inteiros a creditar. Desligar, ou desligar e
 * religar entre dois ticks (ex.: player pausado), descarta a fração ainda não creditada.
 */
class ContadorDeEscuta(private val registro: () -> RegistroDeEstatisticas) {
    private var acumuladoMs = 0L
    private var mudancaVista = 0L

    /** Soma um tick de [ms] tocando e devolve os minutos completados agora (quase sempre 0). */
    fun somar(ms: Long): Int {
        val atual = registro()
        if (atual.mudouEmMs != mudancaVista) {
            mudancaVista = atual.mudouEmMs
            zerar()
        }
        if (!atual.ligado) return 0
        acumuladoMs += ms
        val minutos = (acumuladoMs / MS_POR_MINUTO).toInt()
        acumuladoMs %= MS_POR_MINUTO
        return minutos
    }

    /** Troca de livro: a fração do anterior não vai para o novo. */
    fun zerar() {
        acumuladoMs = 0L
    }
}
