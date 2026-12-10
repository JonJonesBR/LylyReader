// Porte fiel do tokenizador do Haple (Python): a estrutura original é mantida de propósito.
@file:Suppress(
    "CyclomaticComplexMethod", "NestedBlockDepth", "ReturnCount", "LoopWithTooManyJumpStatements",
)

package com.jonjonesbr.audiobookgen.tts

import java.text.Normalizer

/**
 * Tokenizador e normalizador de fonemas para `Haple/tiny-voca-ptbr-kokoro` (Apache-2.0).
 *
 * Portado de `tiny_voca_ptbr/text.py` (derivado de `n4ze3m/tiny-voca`, Apache-2.0).
 */
internal object TinyVocaHapleTokens {
    const val SAMPLE_RATE = 24_000
    const val MAX_TOKENS = 512
    val VOICES = listOf("F", "M")

    const val ID_PAD = 0L
    const val ID_BOS = 1L
    const val ID_EOS = 2L
    const val ID_SP = 3L
    const val ID_UNK = 4L

    private const val PAD = "<pad>"
    private const val BOS = "<bos>"
    private const val EOS = "<eos>"
    private const val SP = "<sp>"
    private const val UNK = "<unk>"

    private val PUNCTUATION = listOf(",", ".", "?", "!", ";", ":", "\"", "'", "(", ")", "—", "…")

    private val CONSONANTS = listOf(
        "p", "b", "t", "d", "k", "ɡ", "f", "v", "s", "z", "ʃ", "ʒ", "x",
        "m", "n", "ɲ", "ŋ", "l", "ʎ", "ɾ", "r", "j", "w", "tʃ", "dʒ"
    ).map { nfd(it) }

    private val VOWELS = listOf(
        "a", "aː", "e", "ɛ", "i", "o", "ɔ", "u", "ə", "æ", "y", "ʊ",
        "ɐ̃", "ũ", "õ",
        "eɪ", "aɪ", "oɪ", "aʊ", "eʊ", "iʊ", "ɛʊ", "uɪ", "ɛɪ", "ɔɪ", "ɐ̃ʊ̃"
    ).map { nfd(it) }

    private val PHONES: List<String> = CONSONANTS + VOWELS
    private val PHONE_SET: Set<String> = PHONES.toHashSet()
    private val VOWEL_SET: Set<String> = VOWELS.toHashSet()
    private val PUNCTUATION_SET: Set<String> = PUNCTUATION.toHashSet()

    val SYMBOLS: List<String> = listOf(PAD, BOS, EOS, SP, UNK) + PUNCTUATION + PHONES
    val SYMBOL_TO_ID: Map<String, Long> = SYMBOLS.withIndex().associate { (i, s) -> s to i.toLong() }

    private val FALLBACK: Map<String, List<String>> = mapOf(
        "ɪ" to listOf("i"),
        "iː" to listOf("i"),
        "ts" to listOf("t", "s"),
        "dz" to listOf("d", "z"),
        "h" to listOf("x"),
        "ɹ" to listOf("ɾ"),
        "θ" to listOf("s"),
        "ð" to listOf("d"),
        "c" to listOf("k"),
        "ɔø" to listOf("ɔ"),
        "ɜ" to listOf("ɛ"),
        "ɜː" to listOf("ɛ"),
        "ʌ" to listOf("a"),
        "ɑ" to listOf("a"),
        "ɑː" to listOf("a"),
        "ɐ" to listOf("a"),
        "ɒ" to listOf("ɔ"),
        "ɔː" to listOf("ɔ"),
        "uː" to listOf("u"),
        "ɛː" to listOf("ɛ"),
        "eː" to listOf("e"),
        "oː" to listOf("o"),
        "ɚ" to listOf("e", "r"),
        "oʊ" to listOf("o", "w"),
        "əʊ" to listOf("o", "w"),
        "ʔ" to emptyList(),
        "ç" to listOf("x"),
        "χ" to listOf("x"),
        "ʁ" to listOf("x"),
        "ɣ" to listOf("ɡ"),
        "β" to listOf("v"),
        "ɫ" to listOf("l"),
        "ɬ" to listOf("l"),
        "ɻ" to listOf("ɾ"),
        "ʀ" to listOf("x"),
        "ø" to listOf("e"),
        "œ" to listOf("ɛ"),
        "ɨ" to listOf("i"),
        "ʉ" to listOf("u"),
        "ɑ̃" to listOf("ɐ̃"),
        "ɔ̃" to listOf("õ"),
        "ɛ̃" to listOf("e", "ŋ"),
        "ĩ" to listOf("i", "ŋ"),
        "ẽ" to listOf("e", "ŋ"),
        "ã" to listOf("ɐ̃"),
        "dʑ" to listOf("dʒ"),
        "tɕ" to listOf("tʃ"),
        "ɕ" to listOf("ʃ"),
        "ʑ" to listOf("ʒ"),
        "ʝ" to listOf("j"),
        "ɟ" to listOf("dʒ"),
        "aɪə" to listOf("a", "j", "a"),
        "aɪɚ" to listOf("a", "j", "e", "r"),
        "iə" to listOf("i", "a"),
        "ʊə" to listOf("u", "a"),
        "eə" to listOf("e", "a"),
        "l̩" to listOf("u", "w"),
        "n̩" to listOf("e", "n"),
        "m̩" to listOf("e", "m"),
        "əl" to listOf("e", "w")
    ).map { (k, v) -> nfd(k) to v.map { nfd(it) } }.toMap()

    private val ABBREVIATIONS = setOf(
        "sr", "sra", "srta", "dr", "dra", "prof", "profa",
        "av", "etc", "vs", "jr", "pág", "tel"
    )

    private val REGEX_RETICENCIAS = Regex("""\.{3,}""")
    private val REGEX_TRAVESSAO = Regex("""-{2,}|\s-\s""")
    private val REGEX_ESPACOS = Regex("""\s+""")
    private val REGEX_PALAVRA_ANTES_PONTO = Regex("""([A-Za-zÀ-ÿ]+)$""")
    private val REGEX_TAG_IDIOMA = Regex("""\((?:_?[a-z0-9]_?){2,3}(?:-(?:_?[a-z0-9]_?)+)*\)""")

    data class Sequencia(
        val ids: LongArray,
        val stress: LongArray,
        val unknown: List<String>
    )

    sealed class Peca {
        data class Pontuacao(val simbolo: String) : Peca()
        data class Texto(val texto: String) : Peca()
    }

    sealed class PecaTokenizacao {
        data class Pontuacao(val simbolo: String) : PecaTokenizacao()
        data class Palavras(val palavras: List<List<Pair<String, Int>>>) : PecaTokenizacao()
    }

    private fun nfd(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)

    fun normalizarPontuacao(texto: String): String {
        val nfkc = Normalizer.normalize(texto, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        for (c in nfkc) {
            sb.append(
                when (c) {
                    '‘', '’', '‚', '‛', '`', '´' -> '\''
                    '“', '”', '„', '‟', '«', '»' -> '"'
                    '–', '―' -> '—'
                    '[', '{' -> '('
                    ']', '}' -> ')'
                    else -> c
                }
            )
        }
        val semReticencias = REGEX_RETICENCIAS.replace(sb.toString(), "…")
        val comTravessao = REGEX_TRAVESSAO.replace(semReticencias, "—")
        return REGEX_ESPACOS.replace(comTravessao, " ").trim()
    }

    fun fatiar(texto: String): List<Peca> {
        val out = mutableListOf<Peca>()
        var start = 0
        for (i in texto.indices) {
            val ch = texto[i]
            val chStr = ch.toString()
            if (chStr !in PUNCTUATION_SET) continue
            val prev = if (i > 0) texto[i - 1] else '\u0000'
            val next = if (i + 1 < texto.length) texto[i + 1] else '\u0000'
            if (ch == '\'' && prev.isLetterOrDigit() && next.isLetterOrDigit()) continue
            if (ch in ".,:" && prev.isDigit() && next.isDigit()) continue
            if (ch == '.') {
                val match = REGEX_PALAVRA_ANTES_PONTO.find(texto.substring(0, i))
                if (match != null && match.groupValues[1].lowercase() in ABBREVIATIONS) continue
                if (prev.isLetter() && next.isLetter()) continue
            }
            val trecho = texto.substring(start, i).trim()
            if (trecho.isNotEmpty()) out.add(Peca.Texto(trecho))
            out.add(Peca.Pontuacao(chStr))
            start = i + 1
        }
        val resto = texto.substring(start).trim()
        if (resto.isNotEmpty()) out.add(Peca.Texto(resto))
        return out
    }

    fun parseEspeak(saida: String): List<List<Pair<String, Int>>> {
        val limpa = REGEX_TAG_IDIOMA.replace(saida, "")
        val palavras = mutableListOf<List<Pair<String, Int>>>()
        for (palavra in limpa.trim().split(REGEX_ESPACOS)) {
            if (palavra.isEmpty()) continue
            val unidades = mutableListOf<Pair<String, Int>>()
            for (raw in palavra.split('_')) {
                var stress = 0
                var unit = raw
                if ('ˈ' in unit) {
                    stress = 1
                    unit = unit.replace("ˈ", "")
                }
                if ('ˌ' in unit) {
                    if (stress == 0) stress = 2
                    unit = unit.replace("ˌ", "")
                }
                val filtrado = buildString(unit.length) {
                    for (c in unit) {
                        if (Character.getType(c) != Character.FORMAT.toInt() && c != '(' && c != ')') {
                            append(c)
                        }
                    }
                }
                val norm = nfd(filtrado)
                if (norm.isNotEmpty()) unidades.add(norm to stress)
            }
            if (unidades.isNotEmpty()) palavras.add(unidades)
        }
        return palavras
    }

    fun canonico(fone: String): List<String>? {
        val norm = nfd(fone)
        if (norm in PHONE_SET) return listOf(norm)
        FALLBACK[norm]?.let { return it }

        val semCombinantes = buildString(norm.length) {
            for (c in norm) {
                val t = Character.getType(c)
                if (t != Character.NON_SPACING_MARK.toInt() &&
                    t != Character.COMBINING_SPACING_MARK.toInt() &&
                    t != Character.ENCLOSING_MARK.toInt()
                ) {
                    append(c)
                }
            }
        }
        val candidatos = listOf(
            semCombinantes,
            semCombinantes.replace("ː", ""),
            "${semCombinantes}ː"
        )
        for (cand in candidatos) {
            if (cand != norm) {
                if (cand in PHONE_SET) return listOf(cand)
                FALLBACK[cand]?.let { return it }
            }
        }
        return null
    }

    fun tokenizar(pecas: List<PecaTokenizacao>): Sequencia? {
        val symbols = mutableListOf(BOS)
        val stress = mutableListOf(0L)
        val unknown = mutableListOf<String>()

        for (peca in pecas) {
            when (peca) {
                is PecaTokenizacao.Pontuacao -> {
                    if (symbols.last() != peca.simbolo) {
                        symbols.add(peca.simbolo)
                        stress.add(0L)
                    }
                }
                is PecaTokenizacao.Palavras -> {
                    for (palavra in peca.palavras) {
                        val ultimo = symbols.last()
                        if (ultimo in PHONE_SET || ultimo == UNK) {
                            symbols.add(SP)
                            stress.add(0L)
                        }
                        for ((fone, nivel) in palavra) {
                            val mapped = canonico(fone) ?: run {
                                unknown.add(fone)
                                listOf(UNK)
                            }
                            if (mapped.isEmpty()) continue
                            val portador = mapped.indexOfFirst { it in VOWEL_SET }.let { if (it >= 0) it else 0 }
                            for ((idx, item) in mapped.withIndex()) {
                                symbols.add(item)
                                stress.add(if (idx == portador) nivel.toLong() else 0L)
                            }
                        }
                    }
                }
            }
        }
        symbols.add(EOS)
        stress.add(0L)

        val temFala = symbols.any { it in PHONE_SET || it == UNK }
        if (!temFala) return null

        val ids = LongArray(symbols.size) { i -> SYMBOL_TO_ID[symbols[i]] ?: ID_UNK }
        return Sequencia(ids = ids, stress = stress.toLongArray(), unknown = unknown)
    }
}
