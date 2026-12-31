package com.jonjonesbr.audiobookgen.domain

import android.content.Context
import android.net.Uri
import com.jonjonesbr.audiobookgen.R

/** Nome de exibicao de uma pasta a partir da Uri SAF (arvore de documentos) — extrai o ultimo
 * segmento do path apos os dois pontos, ou usa um nome generico se nao conseguir. */
fun resolverNomePastaSaf(context: Context, uri: Uri): String {
    return try {
        nomePastaSaf(uri.lastPathSegment, context.getString(R.string.folder_custom))
    } catch (_: Exception) {
        context.getString(R.string.folder_custom)
    }
}

/**
 * Parte pura de [resolverNomePastaSaf]: o nome é o último segmento depois do primeiro dois-pontos (o volume fica
 * antes). Sem dois-pontos, ou na raiz do volume (nada depois), devolve o [fallback].
 */
internal fun nomePastaSaf(segmento: String?, fallback: String): String {
    if (segmento == null) return fallback
    val indice = segmento.indexOf(':')
    if (indice < 0) return fallback
    return segmento.substring(indice + 1).split("/").last().ifBlank { fallback }
}
