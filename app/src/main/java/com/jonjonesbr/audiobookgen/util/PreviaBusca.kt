package com.jonjonesbr.audiobookgen.util

private const val ANTES = 45
private const val DEPOIS = 80

internal data class PreviaBusca(val texto: String, val destaques: List<IntRange>)

/** Recorta o original perto do primeiro achado, sem separar os dois caracteres de um par substituto. */
internal fun previaBusca(texto: String, trechos: List<IntRange>): PreviaBusca {
    val primeiro = trechos.firstOrNull()
    var inicio = ((primeiro?.first ?: 0) - ANTES).coerceIn(0, texto.length)
    var fim = ((primeiro?.last ?: -1) + 1 + DEPOIS).coerceIn(inicio, texto.length)
    if (inicio > 0 && texto.getOrNull(inicio)?.isLowSurrogate() == true) inicio--
    if (texto.getOrNull(fim)?.isLowSurrogate() == true) fim++
    val prefixo = if (inicio > 0) "…" else ""
    val sufixo = if (fim < texto.length) "…" else ""
    val deslocamento = prefixo.length - inicio
    val destaques = buildList {
        for (trecho in trechos) {
            if (trecho.first >= fim) break
            add((trecho.first + deslocamento)..(minOf(trecho.last, fim - 1) + deslocamento))
        }
    }
    return PreviaBusca(prefixo + texto.substring(inicio, fim) + sufixo, destaques)
}
