// Porte fiel do dizione-ptbr (tabelas de regras do Python): estruturar diferente arriscaria divergir do original.
// A fidelidade é garantida pelo DizionePtbrTest contra as saídas de referência.
@file:Suppress(
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "MagicNumber",
    "NestedBlockDepth",
    "ReturnCount",
    "UseRequire",
)

package com.jonjonesbr.audiobookgen.tts

import java.io.InputStream
import java.math.BigInteger
import java.util.regex.Pattern

/** Um fone com a tonicidade (0 ou 1). */
internal data class Fone(val simbolo: String, val tonica: Int)

/** Pedaço do texto: pontuação ou um trecho de palavras, cada palavra com seus fones. */
internal sealed class Pedaco {
    data class Pontuacao(val sinal: String) : Pedaco()
    data class Palavras(val palavras: List<List<Fone>>) : Pedaco()
}

/** Saída do modelo: símbolos, ids, tonicidade, e os fones fora do inventário (viram `<unk>`). */
internal class Fonemizado(
    val simbolos: List<String>,
    val ids: LongArray,
    val tonica: LongArray,
    val desconhecidos: List<String>,
)

/** O texto não tem palavra, número nem letra para dizer (só pontuação, emoji e afins). */
internal class NadaParaPronunciar(mensagem: String = "o texto não tem o que pronunciar") :
    IllegalArgumentException(mensagem)

/**
 * Fonemizador pt-BR (dizione-ptbr, Apache-2.0, sobre o léxico MFA CC BY 4.0). Porte em Kotlin puro de
 * `engine.py`, `text.py` e `symbols.py`. `pieces`, `pronounce`, `normalize` e `numberToWords` são as funções
 * do Python; `phonemes` é o `phonemize` do `engine.py` (símbolos com `<sp>` e tonicidade); `phonemize` é o do
 * `text.py` (ids do modelo). O léxico e a tabela entram por fluxo e são lidos uma vez, na primeira chamada.
 */
internal class DizionePtbr(
    private val abrirLexico: () -> InputStream,
    private val abrirTabelaAbertura: () -> InputStream,
) {
    private val lexico: Map<String, List<Fone>> by lazy { DizioneDados.lexico(abrirLexico()) }
    private val g2p: DizioneG2p by lazy { DizioneG2p(DizioneDados.tabelaAbertura(abrirTabelaAbertura())) }

    /** Número, moeda, hora, data e abreviação escritos por extenso. */
    fun normalize(texto: String): String = DizioneNormalizacao.normalize(texto)

    /** Cardinal por extenso; [feminino] dá uma/duas/duzentas (para "horas"). */
    fun numberToWords(n: BigInteger, feminino: Boolean = false): String =
        DizioneNormalizacao.numberToWords(n, feminino)

    /** Palavra → fones com tonicidade. Sigla em maiúsculas é soletrada; palavra desconhecida vai por regras. */
    fun pronounce(palavra: String, usarLexico: Boolean = true): List<Fone> {
        val p = java.text.Normalizer.normalize(palavra, java.text.Normalizer.Form.NFC)
        val w = p.lowercase()
        val lex = if (usarLexico) lexico else emptyMap()
        if (PyTexto.ehAsciiAlfa(p) && p.all { it in 'A'..'Z' } && p.length in 2..5 && w !in SIGLAS_LIDAS &&
            (w in SIGLAS_SOLETRADAS || w !in lex)
        ) {
            return soletrar(w, usarLexico)
        }
        if (SIGLA_PLURAL.matches(p) && p.dropLast(1).lowercase() !in SIGLAS_LIDAS) {
            return soletrar(w.dropLast(1), usarLexico) + Fone("s", 0)
        }
        if (w !in lex && PyTexto.ehAscii(p) && PyTexto.ehAlfa(p) && MAIUSCULAS_JUNTAS.containsMatchIn(p) &&
            MINUSCULA.containsMatchIn(p)
        ) {
            // WebGPU -> Web + GPU
            return CAIXA_DAS_PARTES.findAll(p).flatMap { pronounce(it.value, usarLexico) }.toList()
        }
        lex[w]?.let { fones -> return if (w in FUNCOES) fones.map { Fone(it.simbolo, 0) } else fones }
        if (!VOGAL_MINUSCULA.containsMatchIn(w) && w.length > 1 && PyTexto.ehAlfa(w)) return soletrar(w, usarLexico)
        if (w.contains('-')) {
            return w.split('-').filter { it.isNotEmpty() }.flatMap { pronounce(it, usarLexico) }
        }
        val fones = g2p.fonemizarPalavra(w)
        return if (w in FUNCOES) fones.map { Fone(it.simbolo, 0) } else fones
    }

    /** Texto → pedaços (pontuação e palavras com fones), o formato que o front end do tiny-voca espera. */
    fun pieces(texto: String, usarLexico: Boolean = true): List<Pedaco> {
        val out = mutableListOf<Pedaco>()
        var palavras = mutableListOf<List<Fone>>()
        for (tok in tokens(limpar(texto))) {
            if (PyTexto.ehEspacos(tok)) continue
            if (LETRA_INICIAL.matcher(tok).lookingAt()) {
                palavras.add(pronounce(tok, usarLexico))
            } else if (tok in DizioneSimbolos.PONTUACAO) {
                if (palavras.isNotEmpty()) {
                    out.add(Pedaco.Palavras(palavras))
                    palavras = mutableListOf()
                }
                out.add(Pedaco.Pontuacao(tok))
            }
        }
        if (palavras.isNotEmpty()) out.add(Pedaco.Palavras(palavras))
        return out
    }

    /**
     * Texto → símbolos do `engine.py` (`<bos>`, palavras separadas por `<sp>`, pontuação própria, `<eos>`), com
     * a tonicidade de cada um. Símbolo fora do inventário vira `<unk>`.
     */
    fun phonemes(texto: String, usarLexico: Boolean = true, normalizar: Boolean = true): List<Fone> {
        val out = mutableListOf(Fone(DizioneSimbolos.BOS, 0))
        var pendente = false
        for (tok in tokens(limpar(texto, normalizar))) {
            if (PyTexto.ehEspacos(tok)) {
                pendente = out.size > 1
                continue
            }
            if (LETRA_INICIAL.matcher(tok).lookingAt()) {
                if (pendente) out.add(Fone(DizioneSimbolos.SP, 0))
                pendente = false
                for (f in pronounce(tok, usarLexico)) {
                    val simbolo = if (f.simbolo in DizioneSimbolos.ID) f.simbolo else DizioneSimbolos.UNK
                    out.add(Fone(simbolo, f.tonica))
                }
            } else if (tok in DizioneSimbolos.PONTUACAO) {
                out.add(Fone(tok, 0))
                if (tok == "(" || tok == "\"" || tok == "'") pendente = false
            }
        }
        out.add(Fone(DizioneSimbolos.EOS, 0))
        return out
    }

    /**
     * Texto → ids do modelo (`text.py`): um símbolo por fone do inventário, `<sp>` entre palavras e a pontuação
     * como símbolo próprio. Texto vazio lança [IllegalArgumentException]; sem fone algum, [NadaParaPronunciar].
     */
    fun phonemize(texto: String): Fonemizado {
        if (PyTexto.strip(texto).isEmpty()) throw IllegalArgumentException("o texto não pode estar vazio")
        return tokenizar(pieces(texto))
    }

    private fun tokenizar(pedacos: List<Pedaco>): Fonemizado {
        val simbolos = mutableListOf(DizioneSimbolos.BOS)
        val tonica = mutableListOf(0)
        val desconhecidos = mutableListOf<String>()
        for (pedaco in pedacos) {
            when (pedaco) {
                is Pedaco.Pontuacao -> if (simbolos.last() != pedaco.sinal) {  // "!!" vira um só
                    simbolos.add(pedaco.sinal)
                    tonica.add(0)
                }
                is Pedaco.Palavras -> for (palavra in pedaco.palavras) {
                    val anterior = simbolos.last()
                    if (anterior in DizioneSimbolos.FONES || anterior == DizioneSimbolos.UNK) {
                        simbolos.add(DizioneSimbolos.SP)
                        tonica.add(0)
                    }
                    for (f in palavra) {
                        val mapeado = if (f.simbolo in DizioneSimbolos.FONES) {
                            f.simbolo
                        } else {
                            desconhecidos.add(f.simbolo)
                            DizioneSimbolos.UNK
                        }
                        simbolos.add(mapeado)
                        tonica.add(f.tonica)
                    }
                }
            }
        }
        simbolos.add(DizioneSimbolos.EOS)
        tonica.add(0)
        if (simbolos.none { it in DizioneSimbolos.FONES || it == DizioneSimbolos.UNK }) throw NadaParaPronunciar()
        return Fonemizado(
            simbolos = simbolos,
            ids = simbolos.map { DizioneSimbolos.ID.getValue(it).toLong() }.toLongArray(),
            tonica = tonica.map { it.toLong() }.toLongArray(),
            desconhecidos = desconhecidos,
        )
    }

    /** Letras em sequência; só a última é tônica (GPU = jê-pê-ˈu), senão o sigla sai lento. */
    private fun soletrar(w: String, usarLexico: Boolean): List<Fone> {
        val out = mutableListOf<Fone>()
        for (c in w) {
            out += pronounce(NOMES_DAS_LETRAS[c.toString()] ?: c.toString(), usarLexico)
        }
        val ultima = out.indexOfLast { it.tonica != 0 }
        return out.mapIndexed { i, f -> Fone(f.simbolo, if (i == ultima) 1 else 0) }
    }

    /** Pontuação de TTS e hífen viram o que o modelo conhece, antes de separar os tokens. */
    private fun limpar(texto: String, normalizar: Boolean = true): String {
        var t = if (normalizar) normalize(texto) else texto
        for ((a, b) in TROCAS_DE_PONTUACAO) t = t.replace(a, b)
        return t
    }

    private fun tokens(t: String): List<String> {
        val m = TOKEN.matcher(t)
        val out = ArrayList<String>()
        while (m.find()) out.add(m.group())
        return out
    }

    private companion object {
        val TOKEN: Pattern = Pattern.compile(
            "[a-záàâãéêíóôõúüç]+(?:-[a-záàâãéêíóôõúüç]+)*|[,.;:?!…—\"'()]|[${PyTexto.ESPACOS}]+|[^${PyTexto.ESPACOS}]",
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
        )
        val LETRA_INICIAL: Pattern = Pattern.compile(
            "[a-záàâãéêíóôõúüç]",
            Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
        )
        val TROCAS_DE_PONTUACAO = listOf(
            "“" to "\"", "”" to "\"", "‘" to "'", "’" to "'", "–" to "—",
            "-" to "—", "[" to "(", "]" to ")", "«" to "\"", "»" to "\"",
        )
        val FUNCOES = (
            "o a os as um uma uns umas e de da do das dos em no na nos nas ao aos à às por pelo pela pelos " +
                "pelas com sem para pra pro que se me te lhe lhes vos mas ou já"
            ).split(" ").toSet()
        val SIGLAS_SOLETRADAS = "ia ti tv pc rg ui ux ai ue eua".split(" ").toSet()
        val SIGLAS_LIDAS = (
            "onu otan nasa fifa unesco unicef pix enem sus cep detran ibama inmetro sebrae senai sesc sesi usp " +
                "unicamp embrapa anatel anvisa aneel inpe opep ok"
            ).split(" ").toSet()
        val NOMES_DAS_LETRAS = mapOf(
            "a" to "a", "b" to "bê", "c" to "cê", "d" to "dê", "e" to "é", "f" to "éfi", "g" to "gê", "h" to "agá",
            "i" to "i", "j" to "jota", "k" to "cá", "l" to "éli", "m" to "ême", "n" to "êni", "o" to "ó", "p" to "pê",
            "q" to "quê", "r" to "érri", "s" to "ésse", "t" to "tê", "u" to "u", "v" to "vê", "w" to "dáblio",
            "x" to "xis", "y" to "ípsilon", "z" to "zê",
        )
        val SIGLA_PLURAL = Regex("[A-Z]{2,5}s")
        val MAIUSCULAS_JUNTAS = Regex("[A-Z]{2}")
        val MINUSCULA = Regex("[a-z]")
        val CAIXA_DAS_PARTES = Regex("[A-Z]{2,}(?![a-z])|[A-Z]?[a-z]+|[A-Z]")
        val VOGAL_MINUSCULA = Regex("[aeiouáàâãéêíóôõú]")
    }
}

/**
 * Tabela de símbolos do front end: ordem e nomes são fixos (acrescentar só no fim, como no `symbols.py`).
 * Os fones com combinante ficam como literais em NFC, conferidos contra o symbols.py do Python.
 */
internal object DizioneSimbolos {
    const val PAD = "<pad>"
    const val BOS = "<bos>"
    const val EOS = "<eos>"
    const val SP = "<sp>"
    const val UNK = "<unk>"

    val PONTUACAO: List<String> = listOf(",", ".", "?", "!", ";", ":", "\"", "'", "(", ")", "—", "…")

    val FONES: List<String> = listOf(
        // consoantes
        "p", "b", "t", "d", "k", "ɡ", "f", "v", "s", "z", "ʃ", "ʒ", "x", "m", "n", "ɲ", "l",
        "ʎ", "ɾ", "tʃ", "dʒ",
        // semivogais
        "j", "w", "j̃", "w̃",
        // vogais orais
        "a", "ɐ", "e", "ɛ", "i", "o", "ɔ", "u",
        // vogais nasais
        "ɐ̃", "ẽ", "ĩ", "õ", "ũ",
    )

    /** Os 55 símbolos na ordem fixa: especiais, pontuação e fones. */
    val SIMBOLOS: List<String> = listOf(PAD, BOS, EOS, SP, UNK) + PONTUACAO + FONES

    val ID: Map<String, Int> = SIMBOLOS.withIndex().associate { it.value to it.index }
}
