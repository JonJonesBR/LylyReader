package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.ui.cortarNoFimDeFrase

/** Teto da prévia, o mesmo da comparação de vozes. */
const val LIMITE_DA_PREVIA = 300

/**
 * Trecho da prévia e de onde ele saiu. [texto] é o do livro (para mostrar); [falado] já leva o dicionário de
 * pronúncia. [capitulo] é nulo quando o livro não tem capítulos; [avancou] diz que o primeiro capítulo incluído
 * não tinha o que falar e o trecho veio de um posterior.
 */
data class TrechoDePrevia(
    val texto: String,
    val falado: String,
    val capitulo: Int?,
    val tituloDoCapitulo: String?,
    val paragrafo: Int,
    val avancou: Boolean
)

private class Trecho(val capitulo: Int?, val titulo: String?, val indices: IntRange)

/**
 * Começo do primeiro capítulo que será convertido, sem passar para o seguinte. [incluidos] são os índices dos
 * capítulos marcados (vazio = livro inteiro, como na conversão). Cabeçalhos são pulados; só valem quando nenhum
 * capítulo incluído tem corpo. Nulo = prévia indisponível (não há texto). Não altera as listas recebidas.
 */
fun previaDoPrimeiroCapitulo(
    paragrafos: List<Paragrafo>,
    capitulos: List<Capitulo>,
    incluidos: Set<Int> = emptySet(),
    dicionario: PronunciationDictionary = PronunciationDictionary.EMPTY,
    limite: Int = LIMITE_DA_PREVIA
): TrechoDePrevia? {
    val trechos = trechosIncluidos(paragrafos.size, capitulos, incluidos)
    val teto = limite.coerceIn(1, LIMITE_DA_PREVIA)
    for (aceitaCabecalho in listOf(false, true)) {
        trechos.forEachIndexed { ordem, trecho ->
            val falaveis = trecho.indices.filter { i ->
                val texto = paragrafos[i].texto.trim()
                texto.isNotEmpty() && (aceitaCabecalho || !ehCabecalho(texto, trecho.titulo))
            }
            if (falaveis.isNotEmpty()) {
                val textos = falaveis.asSequence().map { paragrafos[it].texto.trim() }
                return TrechoDePrevia(
                    texto = comecoDe(textos, teto),
                    falado = comecoDe(textos.map(dicionario::apply), teto),
                    capitulo = trecho.capitulo,
                    tituloDoCapitulo = trecho.titulo,
                    paragrafo = falaveis.first(),
                    avancou = ordem > 0
                )
            }
        }
    }
    return null
}

/** Parágrafos de cada capítulo incluído, sempre dentro da lista e nunca além do começo do seguinte. */
private fun trechosIncluidos(total: Int, capitulos: List<Capitulo>, incluidos: Set<Int>): List<Trecho> {
    if (capitulos.isEmpty()) return listOf(Trecho(null, null, 0 until total))
    val indices = if (incluidos.isEmpty()) capitulos.indices.toList() else incluidos.sorted()
    return indices.filter { it in capitulos.indices }.map { i ->
        val capitulo = capitulos[i]
        val seguinte = capitulos.getOrNull(i + 1)?.indiceParagrafoInicio ?: total
        val fim = minOf(capitulo.indiceParagrafoFim.coerceIn(-1, total - 1) + 1, seguinte.coerceIn(0, total))
        Trecho(i, capitulo.titulo, capitulo.indiceParagrafoInicio.coerceAtLeast(0) until fim)
    }
}

/** O parágrafo só repete o título do capítulo (ou uma das partes de um título juntado com ": "). */
private fun ehCabecalho(texto: String, titulo: String?): Boolean =
    titulo != null && (listOf(titulo) + titulo.split(": ")).any { it.trim().equals(texto, ignoreCase = true) }

/** Junta parágrafos só até passar do [teto] e corta no fim de uma frase, sem partir caractere. */
private fun comecoDe(textos: Sequence<String>, teto: Int): String {
    val junto = StringBuilder()
    for (texto in textos) {
        if (junto.isNotEmpty()) junto.append("\n\n")
        junto.append(texto)
        if (junto.length > teto) break
    }
    return cortarNoFimDeFrase(junto.toString(), teto)
}
