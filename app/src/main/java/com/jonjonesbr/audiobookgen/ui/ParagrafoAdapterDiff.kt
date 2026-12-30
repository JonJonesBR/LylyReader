package com.jonjonesbr.audiobookgen.ui

private fun faixaEfetiva(inicio: Int?, fim: Int?, total: Int): IntRange {
    if (inicio == null || fim == null || total <= 0) return IntRange.EMPTY
    val ini = maxOf(0, inicio)
    val end = minOf(total - 1, fim)
    return if (inicio <= fim && ini <= end) ini..end else IntRange.EMPTY
}

/** Índices que entraram ou saíram da seleção de intervalo de parágrafos. */
internal fun posicoesSelecaoAlteradas(
    inicioAntigo: Int?,
    fimAntigo: Int?,
    inicioNovo: Int?,
    fimNovo: Int?,
    total: Int
): List<Int> {
    val antiga = faixaEfetiva(inicioAntigo, fimAntigo, total)
    val nova = faixaEfetiva(inicioNovo, fimNovo, total)
    if (antiga == nova) return emptyList()
    val alterados = ArrayList<Int>()
    for (i in antiga) if (i !in nova) alterados.add(i)
    for (i in nova) if (i !in antiga) alterados.add(i)
    alterados.sort()
    return alterados
}

/** Índices de parágrafos cujos destaques mudaram entre [antigos] e [novos]. */
internal fun posicoesDestaquesAlteradas(
    antigos: Map<Int, List<IntRange>>,
    novos: Map<Int, List<IntRange>>,
    total: Int
): List<Int> {
    if (total <= 0) return emptyList()
    val chaves = LinkedHashSet<Int>(antigos.size + novos.size)
    chaves.addAll(antigos.keys)
    chaves.addAll(novos.keys)
    return chaves.filter { it in 0 until total && antigos[it] != novos[it] }.sorted()
}

/** Índices de parágrafos que participavam ou passaram a participar da busca. */
internal fun posicoesBuscaAlteradas(
    antigos: List<Int>,
    novos: List<Int>,
    total: Int
): List<Int> {
    if (total <= 0) return emptyList()
    val alterados = LinkedHashSet<Int>(antigos.size + novos.size)
    for (p in antigos) if (p in 0 until total) alterados.add(p)
    for (p in novos) if (p in 0 until total) alterados.add(p)
    return alterados.sorted()
}
