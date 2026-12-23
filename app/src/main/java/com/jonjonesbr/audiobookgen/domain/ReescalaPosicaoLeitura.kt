package com.jonjonesbr.audiobookgen.domain

/**
 * Posição de leitura gravada com outra divisão do texto (por exemplo, um PDF extraído por outra versão
 * do app, com mais ou menos parágrafos). A posição é um índice (0 a total-1), então a conta é de índice para
 * índice: o primeiro continua no primeiro e o último no último. Arredonda pelo mais próximo.
 * Sem total salvo, sem posição (-1) ou com o mesmo total, devolve a posição como está.
 */
fun reescalarPosicaoLeitura(posicao: Int, totalSalvo: Int, totalAtual: Int): Int {
    if (posicao < 0 || totalSalvo <= 0 || totalAtual <= 0 || totalSalvo == totalAtual) return posicao
    val maximoSalvo = (totalSalvo - 1).toLong()
    val maximoAtual = (totalAtual - 1).toLong()
    if (maximoSalvo == 0L) return 0
    val posicaoLimitada = posicao.toLong().coerceIn(0L, maximoSalvo)
    val nova = (posicaoLimitada * maximoAtual + maximoSalvo / 2) / maximoSalvo
    return nova.coerceIn(0L, maximoAtual).toInt()
}

/**
 * Marcadores e destaques de um livro guardam só o índice do parágrafo (sem trecho do texto), então migram pela
 * mesma proporção da posição. Os itens são devolvidos todos, na mesma ordem: nada some na migração.
 */
fun <T> reindexarItensDoLivro(
    itens: List<T>,
    indiceDe: (T) -> Int,
    comIndice: (T, Int) -> T,
    totalSalvo: Int,
    totalAtual: Int,
): List<T> = itens.map { item -> comIndice(item, reescalarPosicaoLeitura(indiceDe(item), totalSalvo, totalAtual)) }
