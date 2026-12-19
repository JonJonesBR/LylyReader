package com.jonjonesbr.audiobookgen.data

const val MAX_ITENS_HISTORICO_FILA = 50

fun isItemHistoricoFila(status: QueueStatus): Boolean =
    status == QueueStatus.CONCLUIDO || status == QueueStatus.ERRO

fun isStatusHistoricoFila(statusName: String): Boolean =
    statusName == QueueStatus.CONCLUIDO.name || statusName == QueueStatus.ERRO.name

/**
 * Seleciona os itens a persistir preservando todos os ativos (PENDENTE, PROCESSANDO e PAUSADO)
 * e preenchendo as vagas restantes até [maxTotal] com os últimos itens de histórico
 * (CONCLUIDO e ERRO), mantendo a ordem original da lista.
 */
fun <T> itensParaPersistir(
    items: List<T>,
    isHistorico: (T) -> Boolean,
    maxTotal: Int = MAX_ITENS_HISTORICO_FILA,
): List<T> {
    val indicesHistorico = items.indices.filter { isHistorico(items[it]) }
    val qtdAtivos = items.size - indicesHistorico.size
    val vagasHistorico = (maxTotal - qtdAtivos).coerceAtLeast(0)
    val descartar = indicesHistorico.size - vagasHistorico
    return if (items.size <= maxTotal || descartar <= 0) {
        items
    } else {
        val indicesDescartados = indicesHistorico.take(descartar).toHashSet()
        items.filterIndexed { index, _ -> index !in indicesDescartados }
    }
}
