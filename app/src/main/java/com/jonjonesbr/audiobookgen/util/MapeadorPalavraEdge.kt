package com.jonjonesbr.audiobookgen.util

import java.io.File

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
// Quantos tokens seguidos (número, símbolo ou link) um mesmo destaque pode cobrir ("R$ 15").
private const val MAX_TOKENS_EXPANSAO = 2
private const val TOLERANCIA_GAP_PALAVRAS_MS = 120L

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
        if (tokenAtual.expansivel) ctx.registrar(ctx.marcas[idxMarca], intervaloExpansao(ctx, idxToken))
        idxToken to (idxMarca + 1)
    }
}

/**
 * Número, símbolo ou link que o normalizador trocou por palavras ("R$ 15" → "quinze reais"; URL → "link"):
 * as marcas não casam com o token, então o destaque cobre o token e os números/símbolos colados depois.
 */
private fun intervaloExpansao(ctx: ContextoAlinhamento, idxToken: Int): IntRange {
    var fim = idxToken
    val limite = minOf(idxToken + MAX_TOKENS_EXPANSAO, ctx.tokens.lastIndex)
    while (fim < limite && ctx.tokens[fim + 1].expansivel) fim++
    return ctx.tokens[idxToken].intervalo.first..ctx.tokens[fim].intervalo.last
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
