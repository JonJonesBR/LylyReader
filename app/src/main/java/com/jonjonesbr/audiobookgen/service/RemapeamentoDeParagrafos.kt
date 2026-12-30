package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo

/** Os dois textos têm os mesmos parágrafos, na mesma ordem (o mesmo objeto conta como igual sem comparar). */
internal fun mesmoTexto(antigos: List<Paragrafo>, novos: List<Paragrafo>): Boolean =
    novos === antigos || (novos.size == antigos.size &&
        novos.indices.all { novos[it].texto == antigos[it].texto })

/**
 * Onde fica, em [novos], o parágrafo [indice] de [antigos]. Procura, nesta ordem, o texto [ancora] (o parágrafo
 * que play() começou a ler) e o texto antigo; primeiro iguais, depois iguais ignorando espaços, pontuação e
 * maiúsculas (a limpeza costuma mexer só nisso); entre vários, o mais perto da mesma proporção do livro. Sem
 * nenhum, a própria proporção. -1 quando [indice] já era inválido.
 */
@Suppress("ReturnCount")
internal fun remapearIndice(antigos: List<String>, novos: List<String>, indice: Int, ancora: String? = null): Int {
    if (indice !in antigos.indices || novos.isEmpty()) return -1
    val estimado = (indice.toLong() * novos.size / antigos.size).toInt().coerceIn(0, novos.lastIndex)
    val alvos = listOfNotNull(ancora, antigos[indice]).distinct()
    for (alvo in alvos) {
        maisPerto(novos, estimado) { it == alvo }?.let { return it }
    }
    for (alvo in alvos) {
        val normalizado = normalizarParaComparar(alvo)
        if (normalizado.isNotEmpty()) {
            maisPerto(novos, estimado) { normalizarParaComparar(it) == normalizado }?.let { return it }
        }
    }
    return estimado
}

/** Começa na posição provável. No empate vale a anterior, como na busca desde o começo. */
internal inline fun maisPerto(novos: List<String>, estimado: Int, aceita: (String) -> Boolean): Int? {
    for (distancia in 0..maxOf(estimado, novos.lastIndex - estimado)) {
        val antes = estimado - distancia
        val depois = estimado + distancia
        val encontrado = when {
            antes >= 0 && aceita(novos[antes]) -> antes
            distancia > 0 && depois <= novos.lastIndex && aceita(novos[depois]) -> depois
            else -> null
        }
        if (encontrado != null) return encontrado
    }
    return null
}

private fun normalizarParaComparar(texto: String): String =
    texto.lowercase().filter { it.isLetterOrDigit() }

/** Vista sem cópia usada apenas durante o remapeamento. */
internal class TextosDosParagrafos(private val paragrafos: List<Paragrafo>) : AbstractList<String>() {
    override val size: Int get() = paragrafos.size
    override fun get(index: Int): String = paragrafos[index].texto
}
