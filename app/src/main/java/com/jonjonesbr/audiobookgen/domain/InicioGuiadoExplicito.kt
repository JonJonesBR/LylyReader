package com.jonjonesbr.audiobookgen.domain

/** Aceita apenas um parágrafo existente para o início solicitado. */
object InicioGuiadoExplicito {
    fun indice(solicitado: Int, total: Int): Int? = solicitado.takeIf { it in 0 until total }

    fun pontoDeTroca(narrado: Int?, visivel: Int?, total: Int): Int? =
        indice(narrado ?: -1, total) ?: indice(visivel ?: -1, total)
}
