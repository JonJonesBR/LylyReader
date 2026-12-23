package com.jonjonesbr.audiobookgen.domain

/**
 * Posição de leitura gravada com outra divisão do texto (por exemplo, um PDF extraído por outra versão
 * do app, com mais ou menos parágrafos). A posição é um índice (0 a total-1), então a conta é de índice para
 * índice: o primeiro continua no primeiro e o último no último. Arredonda pelo mais próximo.
 * Sem total salvo, sem posição (-1) ou com o mesmo total, devolve a posição como está.
 */
fun reescalarPosicaoLeitura(posicao: Int, totalSalvo: Int, totalAtual: Int): Int {
    val semTotais = totalSalvo <= 0 || totalAtual <= 0
    return when {
        posicao < 0 || semTotais || totalSalvo == totalAtual -> posicao
        totalSalvo == 1 -> 0
        else -> indiceProporcional(posicao, totalSalvo, totalAtual)
    }
}

private fun indiceProporcional(posicao: Int, totalSalvo: Int, totalAtual: Int): Int {
    val maximoSalvo = (totalSalvo - 1).toLong()
    val maximoAtual = (totalAtual - 1).toLong()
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

/**
 * Antes de a posição salva ser restaurada (texto ainda em limpeza), a lista está no topo e na divisão antiga:
 * gravar nessa hora perderia a posição. Com a leitura guiada ativa, o índice vem dela e vale.
 */
fun podeSalvarPosicao(rolagemRestaurada: Boolean, indiceGuiada: Int): Boolean =
    rolagemRestaurada || indiceGuiada >= 0
