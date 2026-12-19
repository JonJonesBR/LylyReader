package com.jonjonesbr.audiobookgen.service

/** Relógio monotônico, do término de uma unidade até o retorno de tocarTrecho na seguinte.
 * A referência é a pausa natural antes de descontar o atraso do player. Não mede silêncio dentro do áudio.
 */
internal data class IntervaloDeNarracao(
    private val fimNs: Long,
    private val comandos: Long,
    val pausaMs: Int
) {
    fun medirMs(inicioNs: Long, comandosAtuais: Long): Long? {
        if (comandos != comandosAtuais) return null
        return (inicioNs - fimNs).takeIf { it >= 0 }?.div(NS_POR_MS)
    }

    fun excessoMs(intervaloMs: Long): Long = (intervaloMs - pausaMs).coerceAtLeast(0L)

    private companion object {
        const val NS_POR_MS = 1_000_000L
    }
}
