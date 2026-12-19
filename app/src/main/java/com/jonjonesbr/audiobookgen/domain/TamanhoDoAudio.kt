package com.jonjonesbr.audiobookgen.domain

import kotlin.math.ceil
import kotlin.time.Duration

private const val EDGE_BYTES_POR_SEGUNDO = 6000L
private const val AAC_BYTES_POR_SEGUNDO = 8000L
private const val BYTES_POR_MB = 1_000_000.0

/** Arquivo final, sem os temporários. MP3 Edge a 48 kbps ou referência AAC a 64 kbps. */
internal fun tamanhoEstimadoMb(duracao: Duration, motor: String): Long {
    val taxa = if (motor == "edge") EDGE_BYTES_POR_SEGUNDO else AAC_BYTES_POR_SEGUNDO
    return ceil(duracao.inWholeSeconds.toDouble() * taxa / BYTES_POR_MB).toLong().coerceAtLeast(1L)
}
