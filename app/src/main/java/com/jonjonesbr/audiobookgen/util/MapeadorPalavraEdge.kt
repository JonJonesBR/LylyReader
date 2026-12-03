package com.jonjonesbr.audiobookgen.util

import java.io.File
import java.text.Normalizer

/**
 * Evento `WordBoundary` bruto coletado do Edge TTS em milissegundos na linha do tempo do áudio.
 */
data class MarcaPalavraEdge(
    val inicioMs: Long,
    val fimMs: Long,
    val texto: String
)

/**
 * Intervalo no texto exibido (inclusivo, no padrão `inicio..fim` usado por `ParagrafoAdapter`)
 * sincronizado com a janela `[inicioMs, fimMs]` do áudio.
 */
data class PalavraSincronizada(
    val inicioMs: Long,
    val fimMs: Long,
    val intervalo: IntRange
)

private data class TokenExibido(
    val intervalo: IntRange,
    val chave: String,
    val expansivel: Boolean
)

private class ContextoAlinhamento(
    val tokens: List<TokenExibido>,
    val marcas: List<MarcaPalavraEdge>,
    val deslocamentoBase: Int,
    val saida: MutableList<PalavraSincronizada> = ArrayList(marcas.size)
) {
    fun registrar(marca: MarcaPalavraEdge, intervaloLocal: IntRange) {
        val inicio = intervaloLocal.first + deslocamentoBase
        val fim = intervaloLocal.last + deslocamentoBase
        saida += PalavraSincronizada(marca.inicioMs, marca.fimMs, inicio..fim)
    }
}

private const val JANELA_EXPANSAO_MARCAS = 8
private const val JANELA_PULO_TOKENS = 3
private const val JANELA_UNIAO_TOKENS = 4
private const val TOLERANCIA_GAP_PALAVRAS_MS = 120L
private const val MAX_LEN_ABREVIACAO = 4
private val SIMBOLOS_TOKEN = setOf('%', '$', 'º', 'ª', '°')
private val SEPARADORES_EXTRA_TOKEN = setOf('-', '—', '–')
private val REGEX_DIACRITICOS = Regex("\\p{Mn}+")

private val ABREVIACOES_CONHECIDAS = mapOf(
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

/**
 * Mapeia eventos `WordBoundary` do Edge TTS (texto normalizado) para intervalos de caracteres no
 * texto exibido do parágrafo, com tolerância a pontuação, caixa, abreviações, números expandidos,
 * travessões, aspas e deslocamento de trechos parciais da E1a. Função pura, sem dependência Android.
 */
object MapeadorPalavraEdge {

    fun mapear(
        textoExibido: String,
        marcas: List<MarcaPalavraEdge>,
        deslocamentoBase: Int = 0
    ): List<PalavraSincronizada> {
        val tokens = tokenizarExibido(textoExibido)
        if (tokens.isEmpty() || marcas.isEmpty()) return emptyList()
        val ctx = ContextoAlinhamento(tokens, marcas, deslocamentoBase)
        alinharMarcasComTokens(ctx)
        return mesclarMesmoIntervalo(ctx.saida)
    }

    /**
     * Busca binária O(log n) da palavra ativa em [posicaoMs]. Retorna `null` antes da 1ª palavra,
     * após a última palavra ou durante pausas longas (> [TOLERANCIA_GAP_PALAVRAS_MS]) entre palavras.
     */
    fun palavraNoInstante(palavras: List<PalavraSincronizada>, posicaoMs: Long): IntRange? {
        if (palavras.isEmpty() || posicaoMs < palavras.first().inicioMs) return null
        var esq = 0
        var dir = palavras.lastIndex
        var candidato = -1
        while (esq <= dir) {
            val meio = (esq + dir) ushr 1
            if (palavras[meio].inicioMs <= posicaoMs) {
                candidato = meio
                esq = meio + 1
            } else {
                dir = meio - 1
            }
        }
        val atual = palavras.getOrNull(candidato)
        val ativa = atual != null && (
            posicaoMs <= atual.fimMs ||
                (candidato < palavras.lastIndex && posicaoMs - atual.fimMs <= TOLERANCIA_GAP_PALAVRAS_MS)
            )
        return if (ativa) atual!!.intervalo else null
    }

    fun carregarSidecar(audioFile: File): List<MarcaPalavraEdge> =
        LeitorMarcasEdgeJson.carregarSidecar(audioFile)

    fun parseMarcasJson(json: String): List<MarcaPalavraEdge> =
        LeitorMarcasEdgeJson.parse(json)
}

private fun alinharMarcasComTokens(ctx: ContextoAlinhamento) {
    var idxToken = 0
    var idxMarca = 0
    while (idxMarca < ctx.marcas.size && idxToken < ctx.tokens.size) {
        val marca = ctx.marcas[idxMarca]
        val chaveMarca = normalizarChave(marca.texto)
        val tokenAtual = ctx.tokens[idxToken]
        when {
            chaveMarca.isEmpty() -> idxMarca++
            tokenCasaComMarca(tokenAtual, chaveMarca) -> {
                ctx.registrar(marca, tokenAtual.intervalo)
                idxToken++
                idxMarca++
            }
            else -> {
                val avanco = resolverDesalinhamento(ctx, idxToken, idxMarca, chaveMarca)
                idxToken = avanco.first
                idxMarca = avanco.second
            }
        }
    }
}

private fun resolverDesalinhamento(
    ctx: ContextoAlinhamento,
    idxToken: Int,
    idxMarca: Int,
    chaveMarca: String
): Pair<Int, Int> {
    val tokenAtual = ctx.tokens[idxToken]
    val combinadoOuExpansao = tentarUnirTokensParaMarca(ctx, idxToken, idxMarca, chaveMarca)
        ?: if (tokenAtual.expansivel) tentarAncoraExpansao(ctx, idxToken, idxMarca) else null
    if (combinadoOuExpansao != null) return combinadoOuExpansao

    val fim = minOf(idxToken + JANELA_PULO_TOKENS, ctx.tokens.lastIndex)
    val proxToken = ((idxToken + 1)..fim).firstOrNull { tokenCasaComMarca(ctx.tokens[it], chaveMarca) }
    return if (proxToken != null) {
        ctx.registrar(ctx.marcas[idxMarca], ctx.tokens[proxToken].intervalo)
        (proxToken + 1) to (idxMarca + 1)
    } else {
        if (tokenAtual.expansivel) ctx.registrar(ctx.marcas[idxMarca], tokenAtual.intervalo)
        idxToken to (idxMarca + 1)
    }
}

private fun tentarUnirTokensParaMarca(
    ctx: ContextoAlinhamento,
    idxToken: Int,
    idxMarca: Int,
    chaveMarca: String
): Pair<Int, Int>? {
    val inicioChave = ctx.tokens[idxToken].chave
    if (inicioChave.isEmpty() || !chaveMarca.startsWith(inicioChave) || chaveMarca.length == inicioChave.length) {
        return null
    }
    val acumulado = StringBuilder(inicioChave)
    val limiteToken = minOf(idxToken + JANELA_UNIAO_TOKENS, ctx.tokens.lastIndex)
    var fimUnido = -1
    var j = idxToken + 1
    while (j <= limiteToken && fimUnido < 0) {
        acumulado.append(ctx.tokens[j].chave)
        val prefixo = acumulado.toString()
        if (prefixo == chaveMarca) {
            fimUnido = j
        } else if (prefixo.length >= chaveMarca.length || !chaveMarca.startsWith(prefixo)) {
            break
        }
        j++
    }
    if (fimUnido >= 0) {
        val intervalo = ctx.tokens[idxToken].intervalo.first..ctx.tokens[fimUnido].intervalo.last
        ctx.registrar(ctx.marcas[idxMarca], intervalo)
    }
    return if (fimUnido >= 0) (fimUnido + 1) to (idxMarca + 1) else null
}

private fun tentarAncoraExpansao(
    ctx: ContextoAlinhamento,
    idxToken: Int,
    idxMarca: Int
): Pair<Int, Int>? {
    val maxTokens = minOf(2, ctx.tokens.lastIndex - idxToken)
    val limiteMarca = minOf(idxMarca + JANELA_EXPANSAO_MARCAS, ctx.marcas.lastIndex)
    for (saltoTokens in 1..maxTokens) {
        val tokenAncora = ctx.tokens[idxToken + saltoTokens]
        val ancoraMarca = ((idxMarca + 1)..limiteMarca).firstOrNull { j ->
            val chaveJ = normalizarChave(ctx.marcas[j].texto)
            chaveJ.isNotEmpty() && tokenCasaComMarca(tokenAncora, chaveJ)
        } ?: continue
        val intervaloUnido =
            ctx.tokens[idxToken].intervalo.first..ctx.tokens[idxToken + saltoTokens - 1].intervalo.last
        for (k in idxMarca until ancoraMarca) {
            if (normalizarChave(ctx.marcas[k].texto).isNotEmpty()) ctx.registrar(ctx.marcas[k], intervaloUnido)
        }
        return (idxToken + saltoTokens) to ancoraMarca
    }
    return null
}

private fun mesclarMesmoIntervalo(lista: List<PalavraSincronizada>): List<PalavraSincronizada> {
    if (lista.size <= 1) return lista
    val resultado = ArrayList<PalavraSincronizada>(lista.size)
    for (item in lista) {
        val anterior = resultado.lastOrNull()
        if (anterior != null && anterior.intervalo == item.intervalo) {
            resultado[resultado.lastIndex] = anterior.copy(
                inicioMs = minOf(anterior.inicioMs, item.inicioMs),
                fimMs = maxOf(anterior.fimMs, item.fimMs)
            )
        } else {
            resultado += item
        }
    }
    return resultado
}

private fun tokenCasaComMarca(token: TokenExibido, chaveMarca: String): Boolean {
    if (token.chave == chaveMarca) return true
    val expandidas = ABREVIACOES_CONHECIDAS[token.chave]
    return expandidas != null && chaveMarca in expandidas
}

private fun ehSeparadorToken(ch: Char): Boolean = ch.isWhitespace() || ch in SEPARADORES_EXTRA_TOKEN

private fun tokenizarExibido(texto: String): List<TokenExibido> {
    if (texto.isEmpty()) return emptyList()
    val tokens = mutableListOf<TokenExibido>()
    var i = 0
    val n = texto.length
    while (i < n) {
        while (i < n && ehSeparadorToken(texto[i])) i++
        val iniBruto = i
        while (i < n && !ehSeparadorToken(texto[i])) i++
        if (iniBruto < i) {
            criarTokenExibido(texto, iniBruto, i)?.let { tokens += it }
        }
    }
    return tokens
}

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
        expansivel = temDigitoOuSimbolo || temPontoAbreviacao || chave in ABREVIACOES_CONHECIDAS
    )
}

private fun normalizarChave(texto: String): String {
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
