package com.jonjonesbr.audiobookgen.util

/**
 * Resolve a posição de PARÁGRAFO (índice real no RecyclerView) do resultado de busca atual.
 *
 * [resultados] é a lista de parágrafos que contêm o termo buscado (cada entrada já é uma
 * posição de parágrafo); [indiceAtual] é a posição DENTRO dessa lista — "este é o resultado
 * nº 2 de 5" — não a posição do parágrafo em si. Confundir os dois foi um bug real: tanto o
 * highlight do resultado atual quanto o scroll-to comparavam/usavam [indiceAtual] diretamente
 * como se já fosse a posição do parágrafo, fazendo a busca "pular" sempre para os primeiros
 * parágrafos do livro (posição 0, 1, 2…) em vez do parágrafo onde o termo realmente aparece.
 */
fun posicaoResultadoBusca(resultados: List<Int>, indiceAtual: Int): Int? =
    resultados.getOrNull(indiceAtual)

/**
 * Texto preparado para a busca: [normal] é a versão "achatada" (minúsculas, sem acentos, aspas e
 * apóstrofos unificados, espaços repetidos viram um só) e [origem] diz, para cada caractere de
 * [normal], de que posição do texto original ele veio — para destacar o trecho exato achado.
 */
class TextoBuscavel(val normal: String, private val origem: IntArray?) {
    // Na maioria dos parágrafos a normalização não desloca nenhum caractere.
    fun posicaoOriginal(i: Int): Int = origem?.get(i) ?: i
}

private const val LIMITE_ASCII = 128
private const val LIMITE_LATIN1 = 256

// Alguns caracteres viram mais de um ao normalizar ("ﬁ" -> "fi"); o vetor cresce se precisar.
private const val FOLGA_EXPANSAO = 16

private fun Char.ehMarcaCombinante(): Boolean =
    Character.getType(this) == Character.NON_SPACING_MARK.toInt()

/** Versão de um caractere para comparação: "Ç" -> "c", "É" -> "e", "’" -> "'", "“" -> "\"". */
private fun normalizarCaractere(c: Char): String = when (c) {
    '‘', '’', '‚', '‛', '´', '`' -> "'"
    '“', '”', '„', '«', '»' -> "\""
    '‐', '‑', '‒', '–', '—', '―' -> "-"
    else -> if (c.code < LIMITE_ASCII) {
        c.lowercaseChar().toString()
    } else {
        java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFKD)
            .filterNot { it.ehMarcaCombinante() }
            .lowercase()
    }
}

// As letras usuais do português, inglês e espanhol não precisam de uma nova String por ocorrência.
private val LATIN1 = Array(LIMITE_LATIN1) { normalizarCaractere(it.toChar()) }

/** Constrói o mapa de posições só a partir do primeiro deslocamento, como "ﬁ" ou espaços repetidos. */
private class PreparacaoBusca(private val tamanho: Int) {
    private val normal = StringBuilder(tamanho)
    private var origem: IntArray? = null

    fun adicionar(c: Char, indice: Int) {
        val pos = normal.length
        var mapa = origem
        if (mapa == null && indice != pos) {
            mapa = IntArray(tamanho + FOLGA_EXPANSAO) { it }
            origem = mapa
        }
        if (mapa != null) {
            if (pos == mapa.size) {
                mapa = mapa.copyOf(pos * 2)
                origem = mapa
            }
            mapa[pos] = indice
        }
        normal.append(c)
    }

    fun resultado() = TextoBuscavel(normal.toString(), origem)
}

/** Prepara [texto] para a busca (ver [TextoBuscavel]). */
fun prepararParaBusca(texto: String): TextoBuscavel {
    val busca = PreparacaoBusca(texto.length)
    var temTexto = false
    var ultimoFoiEspaco = false
    for (i in texto.indices) {
        val c = texto[i]
        if (c.isWhitespace() || c == ' ') {
            if (!ultimoFoiEspaco && temTexto) busca.adicionar(' ', i)
            ultimoFoiEspaco = true
        } else {
            ultimoFoiEspaco = false
            val letras = if (c.code < LATIN1.size) LATIN1[c.code] else normalizarCaractere(c)
            for (ch in letras) {
                busca.adicionar(ch, i)
                temTexto = true
            }
        }
    }
    return busca.resultado()
}

/** A consulta digitada no mesmo formato de [TextoBuscavel.normal] (sem espaços nas pontas). */
fun normalizarConsulta(consulta: String): String = prepararParaBusca(consulta).normal.trim()

/**
 * Trechos do texto ORIGINAL (posições de caractere) onde [consultaNormal] aparece, ignorando
 * maiúsculas, acentos, tipo de aspas e espaços repetidos. Vazio se não aparece.
 */
fun ocorrenciasBusca(texto: TextoBuscavel, consultaNormal: String): List<IntRange> {
    if (consultaNormal.isEmpty()) return emptyList()
    var i = texto.normal.indexOf(consultaNormal)
    return if (i < 0) emptyList() else buildList {
        while (i >= 0) {
            val fim = i + consultaNormal.length - 1
            add(texto.posicaoOriginal(i)..texto.posicaoOriginal(fim))
            i = texto.normal.indexOf(consultaNormal, fim + 1)
        }
    }
}

/**
 * Índice (dentro de [resultados]) do primeiro resultado a partir de [paragrafoNaTela] — a busca
 * começa onde o leitor está, não no começo do livro. Se não há nenhum depois, volta ao primeiro.
 */
fun indiceInicialBusca(resultados: List<Int>, paragrafoNaTela: Int): Int {
    if (resultados.isEmpty()) return -1
    val i = resultados.indexOfFirst { it >= paragrafoNaTela }
    return if (i >= 0) i else 0
}
