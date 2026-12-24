package com.jonjonesbr.audiobookgen.domain

/**
 * Marcador ou destaque ainda na versão antiga da limpeza: id com prefixo (m: ou d:), parágrafo e offsets gravados.
 * Marcador tem inicio = fim = 0 e trecho vazio.
 */
data class EntradaDaMigracao(
    val id: String,
    val indice: Int,
    val inicio: Int,
    val fim: Int,
    val trecho: String,
)

/**
 * Item de marcador ou destaque no texto novo. Marcador: inicio = fim = 0 e trecho vazio. Destaque: offsets exclusivos
 * no fim, dentro do parágrafo [indice].
 */
data class ItemMigrado(val id: String, val indice: Int, val inicio: Int, val fim: Int, val trecho: String)

/**
 * Migração sem o Python (ele falhou ou não está pronto): o índice segue a regra proporcional da posição quando o total
 * salvo é desta versão do livro; senão só é limitado à faixa do texto novo. Offsets e trecho ficam como estão: nenhum
 * item some nem perde o trecho.
 */
fun migrarProporcional(
    entradas: List<EntradaDaMigracao>,
    totalSalvo: Int,
    totalNovo: Int,
    reescalar: Boolean,
): Map<String, ItemMigrado> {
    val maximoNovo = (totalNovo - 1).coerceAtLeast(0)
    return entradas.associate { entrada ->
        val indice = if (reescalar) {
            reescalarPosicaoLeitura(entrada.indice, totalSalvo, totalNovo)
        } else {
            entrada.indice.coerceIn(0, maximoNovo)
        }
        entrada.id to ItemMigrado(
            id = entrada.id,
            indice = indice,
            inicio = entrada.inicio,
            fim = entrada.fim,
            trecho = entrada.trecho,
        )
    }
}

/** Os itens cujo id tem [prefixo], sem o prefixo (marcadores e destaques vão na mesma chamada ao Python). */
fun itensComPrefixo(itens: Map<String, ItemMigrado>, prefixo: String): Map<String, ItemMigrado> =
    itens.filterKeys { it.startsWith(prefixo) }.mapKeys { it.key.removePrefix(prefixo) }
