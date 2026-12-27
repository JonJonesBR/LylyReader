package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import java.text.Normalizer

/** Início de um trecho no MP3 gerado e o começo do texto dele (gravados pela conversão, ver core_processor_android). */
data class TrechoAudio(val inicioMs: Long, val texto: String)

// Com \p{M}: livro gravado com acento separado da letra (NFD, comum em EPUB/PDF feito no Mac) não quebra a palavra.
private val PALAVRA = Regex("[\\p{L}\\p{M}\\p{N}]+")
private const val PALAVRAS_DA_CHAVE = 6
private const val PALAVRAS_CHAVE_CURTA = 3
private const val PALAVRAS_MINIMAS = 2
/** Tamanho máximo do texto de cada trecho gravado pela conversão (_SINCRONIA_TEXTO_MAX em core_processor_android). */
private const val TEXTO_GRAVADO_MAX = 80
/** Chave longa só vale se achada a até esta distância (em caracteres) do cursor. */
private const val JANELA_CHAVE_LONGA = 200_000
/** Chave curta casa com mais facilidade por acaso, então a janela é menor. */
private const val JANELA_CHAVE_CURTA = 20_000

/** Chaves tentadas em ordem, como (palavras puladas no começo do trecho, tamanho da chave). */
private val CHAVES_EM_ORDEM = listOf(
    0 to PALAVRAS_DA_CHAVE,
    1 to PALAVRAS_DA_CHAVE,
    0 to PALAVRAS_CHAVE_CURTA,
    1 to PALAVRAS_CHAVE_CURTA,
)

/** Um par de índices por palavra, sem guardar um inteiro por caractere nem uma lista de cópias das palavras. */
private class IndicePalavras {
    private var posicoes = IntArray(CAPACIDADE_INICIAL)
    private var origens = IntArray(CAPACIDADE_INICIAL)
    private var quantidade = 0

    fun registrar(posicao: Int, origem: Int) {
        if (quantidade == posicoes.size) {
            posicoes = posicoes.copyOf(quantidade * 2)
            origens = origens.copyOf(quantidade * 2)
        }
        posicoes[quantidade] = posicao
        origens[quantidade++] = origem
    }

    fun origemDe(posicao: Int): Int {
        val i = ultimoAntes(quantidade) { posicoes[it] <= posicao }
        return if (i < 0) 0 else origens[i]
    }

    private companion object {
        const val CAPACIDADE_INICIAL = 1024
    }
}

/** NFKD também desfaz ligaduras. Palavras ASCII já estão normalizadas depois de baixar a caixa. */
private fun normalizar(palavra: String): String {
    val minuscula = palavra.lowercase()
    if (minuscula.all { it <= '\u007f' }) return minuscula
    return Normalizer.normalize(minuscula, Normalizer.Form.NFKD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
}

/** Palavras de um trecho do áudio, normalizadas do mesmo jeito que o índice do livro. */
private fun palavrasNormalizadas(texto: String): List<String> =
    PALAVRA.findAll(texto).map { normalizar(it.value) }.filter { it.isNotEmpty() }.toList()

/**
 * Indexa todos os parágrafos juntos, para que uma chave possa atravessar a fronteira entre dois parágrafos. A posição
 * de cada palavra vem do texto original do parágrafo, então o caractere global continua certo mesmo com acento.
 */
private fun indexar(texto: TextoExtraido, indice: IndicePalavras): String {
    val sb = StringBuilder().append(' ')
    val padrao = PALAVRA.toPattern()
    for (paragrafo in texto.paragrafos) {
        val palavras = padrao.matcher(paragrafo.texto)
        while (palavras.find()) {
            indice.registrar(sb.length, paragrafo.charOffset + palavras.start())
            sb.append(normalizar(palavras.group())).append(' ')
        }
    }
    return sb.toString()
}

/**
 * Âncoras (início em ms → caractere global do livro) para o destaque exato: cada trecho do áudio é procurado no texto
 * pelas primeiras palavras, sempre para frente, a partir do último encontrado. Trecho que não for achado (texto
 * normalizado de outro jeito, parte removida) fica sem âncora e vale a anterior.
 */
fun ancorasDeSincronia(trechos: List<TrechoAudio>, texto: TextoExtraido): List<Pair<Long, Int>> {
    if (trechos.isEmpty() || texto.paragrafos.isEmpty()) return emptyList()
    val indice = IndicePalavras()
    val livro = indexar(texto, indice)
    val ancoras = mutableListOf<Pair<Long, Int>>()
    var cursor = 0
    for (trecho in trechos) {
        val palavras = palavrasNormalizadas(trecho.texto)
        if (palavras.size < PALAVRAS_MINIMAS) continue
        // Texto gravado no limite de caracteres: a última palavra pode vir cortada e fica fora da chave.
        val cortado = trecho.texto.length >= TEXTO_GRAVADO_MAX && palavras.size > PALAVRAS_MINIMAS
        val chave = if (cortado) palavras.dropLast(1) else palavras
        val achado = acharNoIndice(indice, livro, chave, cursor) ?: continue
        ancoras += trecho.inicioMs to achado.first
        cursor = achado.second
    }
    return ancoras
}

/**
 * Procura as palavras do trecho no índice, a partir de [cursor]. Devolve o caractere global do começo do trecho e o
 * novo cursor, ou null se nenhuma chave casar dentro da janela.
 */
private fun acharNoIndice(
    indice: IndicePalavras, livro: String, palavras: List<String>, cursor: Int
): Pair<Int, Int>? {
    for ((pulo, maximo) in CHAVES_EM_ORDEM) {
        // Trecho curto (título, fala breve) usa todas as palavras que tem; pular a 1ª só vale com chave de verdade.
        val tamanho = minOf(maximo, palavras.size - pulo)
        if (tamanho < (if (pulo == 0) PALAVRAS_MINIMAS else PALAVRAS_CHAVE_CURTA)) continue
        val alvo = " " + palavras.subList(pulo, pulo + tamanho).joinToString(" ") + " "
        val janela = if (tamanho >= PALAVRAS_DA_CHAVE) JANELA_CHAVE_LONGA else JANELA_CHAVE_CURTA
        val i = livro.indexOfAte(alvo, cursor, cursor + janela)
        if (i < 0) continue
        // i é o espaço logo antes da primeira palavra da chave. Se a chave pulou a 1ª palavra do trecho (ela pode ser
        // um pedaço), o começo do trecho é o da palavra anterior, que termina nesse mesmo espaço.
        val caractere = indice.origemDe(if (pulo == 0) i + 1 else i)
        return caractere to i + 1
    }
    return null
}

/**
 * Como [String.indexOf], mas só considera começos até [ate]: um trecho que não está no livro não pode varrer o texto
 * inteiro (com milhares de trechos assim, o destaque demorava segundos para aparecer). [alvo] começa com espaço.
 */
private fun String.indexOfAte(alvo: String, de: Int, ate: Int): Int {
    val limite = minOf(ate, length - alvo.length)
    var i = indexOf(alvo[0], de)
    while (i in 0..limite) {
        if (regionMatches(i, alvo, 0, alvo.length)) return i
        i = indexOf(alvo[0], i + 1)
    }
    return -1
}

/**
 * Parágrafo do texto que corresponde à posição [posicaoMs] do audiobook gerado.
 *
 * Com [ancoras] (audiobooks que gravaram o início de cada trecho), cada âncora é um caractere exato do livro. Entre uma
 * âncora e a seguinte o caractere avança pela proporção do tempo, e o parágrafo é o que contém esse caractere. Assim o
 * destaque acompanha o texto mesmo quando um trecho começa no meio de um parágrafo. Sem âncoras (ou antes da primeira),
 * é aproximado:
 *
 * Com as marcas de capítulo do MP3 batendo com os capítulos do texto (mesma quantidade), localiza o capítulo pela
 * marca e só dentro dele usa a proporção do tempo; o erro fica restrito a um capítulo. Sem marcas compatíveis, usa a
 * proporção do livro inteiro. Devolve -1 sem texto ou sem duração.
 */
fun paragrafoNoAudiobook(
    posicaoMs: Long,
    duracaoMs: Long,
    capitulosAudio: List<CapituloAudio>,
    texto: TextoExtraido,
    ancoras: List<Pair<Long, Int>> = emptyList(),
): Int {
    val paragrafos = texto.paragrafos
    if (paragrafos.isEmpty() || duracaoMs <= 0L) return -1
    val i = ultimoAntes(ancoras.size) { ancoras[it].first <= posicaoMs }
    if (i >= 0) {
        val alvo = caractereNaAncora(posicaoMs, ancoras, i, duracaoMs, texto)
        return ultimoAntes(paragrafos.size) { paragrafos[it].charOffset <= alvo }.coerceAtLeast(0)
    }
    val capitulos = texto.capitulos
    if (capitulosAudio.size > 1 && capitulosAudio.size == capitulos.size) {
        val i = capitulosAudio.indexOfLast { it.inicioMs <= posicaoMs }.coerceAtLeast(0)
        val audio = capitulosAudio[i]
        val cap = capitulos[i]
        val inicio = cap.indiceParagrafoInicio.coerceIn(0, paragrafos.lastIndex)
        val fim = cap.indiceParagrafoFim.coerceIn(inicio, paragrafos.lastIndex)
        val dentro = if (audio.fimMs > audio.inicioMs) {
            ((posicaoMs - audio.inicioMs).toDouble() / (audio.fimMs - audio.inicioMs)).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val charInicio = paragrafos[inicio].charOffset
        val charFim = paragrafos[fim].charOffset + paragrafos[fim].texto.length
        val alvo = charInicio + dentro * (charFim - charInicio)
        val deslocamento = ultimoAntes(fim - inicio + 1) { paragrafos[inicio + it].charOffset <= alvo }
        return inicio + deslocamento.coerceAtLeast(0)
    }
    val alvo = (posicaoMs.toDouble() / duracaoMs).coerceIn(0.0, 1.0) * texto.totalChars
    return ultimoAntes(paragrafos.size) { paragrafos[it].charOffset <= alvo }.coerceAtLeast(0)
}

/**
 * Caractere estimado para [posicaoMs], entre a âncora [i] e a seguinte (ou o fim do áudio e do
 * texto), pela proporção do tempo. Se a seguinte não estiver depois no tempo, fica no caractere da atual.
 */
private fun caractereNaAncora(
    posicaoMs: Long,
    ancoras: List<Pair<Long, Int>>,
    i: Int,
    duracaoMs: Long,
    texto: TextoExtraido,
): Double {
    val (inicioMs, inicioChar) = ancoras[i]
    val (fimMs, fimChar) = ancoras.getOrNull(i + 1) ?: (duracaoMs to texto.totalChars)
    return if (fimMs <= inicioMs) {
        inicioChar.toDouble()
    } else {
        val dentro = ((posicaoMs - inicioMs).toDouble() / (fimMs - inicioMs)).coerceIn(0.0, 1.0)
        inicioChar + dentro * (fimChar - inicioChar)
    }
}

internal data class PontoDeNarracao(val indice: Int, val inicio: Int = 0)

/** A divisão é a mesma da guiada, antes de juntar frases curtas para a síntese. */
internal fun inicioDaFrase(texto: String, caractere: Int): Int =
    DivisorDeOracoes.dividirEmOracoes(texto).lastOrNull { it.charsAcumulados <= caractere }?.charsAcumulados ?: 0

/** Sem marca anterior confiável, deixa o leitor usar a posição habitual. */
internal fun fraseNoAudiobook(
    audio: PlayerState,
    texto: TextoExtraido,
    ancoras: List<Pair<Long, Int>>,
): PontoDeNarracao? {
    val ms = audio.currentPosition.toLong()
    val i = ultimoAntes(ancoras.size) { ancoras[it].first <= ms }
    if (i < 0 || ms !in 0L until audio.duration.toLong()) return null
    val alvo = caractereNaAncora(ms, ancoras, i, audio.duration.toLong(), texto)
    val indice = ultimoAntes(texto.paragrafos.size) { texto.paragrafos[it].charOffset <= alvo }
    val paragrafo = texto.paragrafos.getOrNull(indice) ?: return null
    return PontoDeNarracao(indice, inicioDaFrase(paragrafo.texto, alvo.toInt() - paragrafo.charOffset))
}

/**
 * Posição (ms no audiobook) em que começa o parágrafo [indiceParagrafo]: a inversa de [paragrafoNoAudiobook] com
 * âncoras. Entre duas âncoras o tempo é interpolado pela proporção de caracteres. Antes da primeira âncora devolve 0
 * (o áudio começa ali); depois da última, o tempo dela. Sem âncoras ou com parágrafo inexistente, devolve null.
 */
fun posicaoNoAudiobook(indiceParagrafo: Int, texto: TextoExtraido, ancoras: List<Pair<Long, Int>>): Long? {
    return posicaoDaFrase(PontoDeNarracao(indiceParagrafo), texto, ancoras)
}

/** Usa a duração só se a frase estiver no último bloco, onde falta a marca seguinte. */
internal fun posicaoDaFrase(
    ponto: PontoDeNarracao,
    texto: TextoExtraido,
    ancoras: List<Pair<Long, Int>>,
    duracao: () -> Long? = { null },
): Long? {
    val paragrafo = texto.paragrafos.getOrNull(ponto.indice)
    if (paragrafo == null || ancoras.isEmpty()) return null
    val alvo = paragrafo.charOffset + ponto.inicio
    val i = ultimoAntes(ancoras.size) { ancoras[it].second <= alvo }
    return when {
        i < 0 -> 0L
        alvo == ancoras[i].second -> ancoras[i].first
        i + 1 < ancoras.size -> entreDuasAncoras(alvo, ancoras[i], ancoras[i + 1])
        else -> duracao()?.takeIf { it > ancoras[i].first && alvo < texto.totalChars }?.let {
            entreDuasAncoras(alvo, ancoras[i], it to texto.totalChars).coerceAtMost(it - 1)
        } ?: ancoras[i].first
    }
}

/**
 * Tempo em que o caractere [alvo] cai entre a âncora [inicio] e a [fim], pela proporção de caracteres. Divisão para
 * cima, em inteiros: o tempo não fica antes do caractere. Mais 1 ms cobre o arredondamento do ponto flutuante de
 * paragrafoNaAncora, que senão cairia no parágrafo anterior quando a conta dá exata.
 */
private fun entreDuasAncoras(alvo: Int, inicio: Pair<Long, Int>, fim: Pair<Long, Int>): Long {
    val (inicioMs, inicioChar) = inicio
    val (fimMs, fimChar) = fim
    if (fimChar <= inicioChar || fimMs <= inicioMs) return inicioMs
    val numerador = (alvo - inicioChar).toLong() * (fimMs - inicioMs)
    val denominador = (fimChar - inicioChar).toLong()
    return inicioMs + (numerador + denominador - 1) / denominador + 1L
}

/** Maior índice (de 0 a [tamanho] - 1) em que [antes] vale, numa lista em que vale até certo ponto; -1 se nenhum. */
private inline fun ultimoAntes(tamanho: Int, antes: (Int) -> Boolean): Int {
    var inicio = 0
    var fim = tamanho - 1
    var achado = -1
    while (inicio <= fim) {
        val meio = (inicio + fim) ushr 1
        if (antes(meio)) {
            achado = meio
            inicio = meio + 1
        } else {
            fim = meio - 1
        }
    }
    return achado
}
