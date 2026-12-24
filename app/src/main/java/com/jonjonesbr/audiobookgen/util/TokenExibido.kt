package com.jonjonesbr.audiobookgen.util

import java.text.Normalizer

/** Palavra do texto da tela, para casar com as marcas da voz (ver [MapeadorPalavraEdge]). */
internal data class TokenExibido(
    val intervalo: IntRange,
    val chave: String,
    val expansivel: Boolean
)

private const val MAX_LEN_ABREVIACAO = 4
private val SIMBOLOS_TOKEN = setOf('%', '$', 'º', 'ª', '°')
private val TRAVESSOES = setOf('—', '–')
private val REGEX_DIACRITICOS = Regex("\\p{Mn}+")

internal val ABREVIACOES_CONHECIDAS = mapOf(
    "dr" to setOf("doutor", "doutora", "doctor"),
    "dra" to setOf("doutora"),
    "sr" to setOf("senhor"),
    "sra" to setOf("senhora"),
    "srta" to setOf("senhorita"),
    "prof" to setOf("professor", "professora"),
    "profa" to setOf("professora"),
    "pag" to setOf("pagina", "paginas"),
    "cap" to setOf("capitulo", "capitulos"),
    "art" to setOf("artigo", "artigos"),
    "fig" to setOf("figura", "figuras"),
    "etc" to setOf("etcetera"),
    "obs" to setOf("observacao"),
    "tel" to setOf("telefone"),
    "av" to setOf("avenida"),
    "mr" to setOf("mister"),
    "mrs" to setOf("missus"),
    "ms" to setOf("miss", "miz")
)

internal fun tokenizarExibido(texto: String): List<TokenExibido> {
    val tokens = mutableListOf<TokenExibido>()
    var i = 0
    while (i < texto.length) {
        if (ehSeparadorToken(texto[i])) {
            i++
        } else {
            val fim = fimDoToken(texto, i)
            criarTokenExibido(texto, i, fim)?.let { tokens += it }
            i = fim
        }
    }
    return tokens
}

/** Fim da palavra que começa em [inicio]. O hífen separa palavras, menos dentro de link e e-mail. */
private fun fimDoToken(texto: String, inicio: Int): Int {
    var fimDoBloco = inicio
    while (fimDoBloco < texto.length && !texto[fimDoBloco].isWhitespace() && texto[fimDoBloco] !in TRAVESSOES) {
        fimDoBloco++
    }
    val bloco = texto.substring(inicio, fimDoBloco)
    val hifen = bloco.indexOf('-')
    return if (hifen < 0 || ehLinkOuEmail(bloco)) fimDoBloco else inicio + hifen
}

private fun ehSeparadorToken(ch: Char): Boolean = ch.isWhitespace() || ch == '-' || ch in TRAVESSOES

private fun criarTokenExibido(texto: String, iniBruto: Int, fimBruto: Int): TokenExibido? {
    var ini = iniBruto
    var fim = fimBruto
    val ehToken: (Char) -> Boolean = { it.isLetterOrDigit() || it in SIMBOLOS_TOKEN }
    while (ini < fim && !ehToken(texto[ini])) ini++
    while (fim > ini && !ehToken(texto[fim - 1])) fim--
    val trecho = if (ini < fim) texto.substring(ini, fim) else ""
    if (trecho.isEmpty()) return null
    val chave = normalizarChave(trecho)
    val temDigitoOuSimbolo = trecho.any { it.isDigit() || it in SIMBOLOS_TOKEN }
    val temPontoAbreviacao = fim < fimBruto && texto[fim] == '.' && trecho.length <= MAX_LEN_ABREVIACAO
    return TokenExibido(
        intervalo = ini until fim,
        chave = chave,
        expansivel = temDigitoOuSimbolo || temPontoAbreviacao || ehLinkOuEmail(trecho) ||
            chave in ABREVIACOES_CONHECIDAS
    )
}

/** Link e e-mail viram "link" e "e-mail" na fala: as letras não casam com a marca, então o token é expansível. */
private fun ehLinkOuEmail(trecho: String): Boolean =
    '@' in trecho || "://" in trecho || trecho.startsWith("www.", ignoreCase = true)

internal fun normalizarChave(texto: String): String {
    if (texto.isEmpty()) return ""
    val semAcento = REGEX_DIACRITICOS.replace(
        Normalizer.normalize(texto, Normalizer.Form.NFD),
        ""
    )
    val sb = StringBuilder(semAcento.length)
    for (ch in semAcento) {
        if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar())
    }
    return sb.toString()
}
