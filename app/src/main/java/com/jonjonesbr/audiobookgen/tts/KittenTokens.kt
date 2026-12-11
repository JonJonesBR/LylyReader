package com.jonjonesbr.audiobookgen.tts

/**
 * Normalização de fonemas do espeak-ng e tokenização para os modelos KittenTTS 2 (`Pico` / `Nano`).
 *
 * Espelha `kittenml/kittentts2_tiny/frontend/espeak.py` e `phonemize_v1.py`/`phonemize_v2.py`
 * (Apache-2.0) sem dependências Android para rodar direto na JVM.
 */
internal object KittenTokens {
    const val SAMPLE_RATE = 24_000
    const val END_TOKEN = 10L
    const val PAUSA_ENTRE_FRASES_MS = 150
    const val DIM_ESTILO = 256
    const val MAX_TOKENS_POR_TRECHO = 500

    private val PONTUACAO_FINAL = setOf('.', '!', '?', ',', ';', ':')
    private val PONTUACAO_VOCAB = setOf(',', '.', '!', '?', ';', ':', '—', '…', '(', ')', '"', '“', '”')
    private val ABERTURA = setOf('(', '“', '"')
    private val ESPACOS = Regex("\\s+")

    // Ordenado do mais longo para o mais curto para evitar substituições parciais.
    private val E2M: List<Pair<String, String>> = listOf(
        "a^ɪ" to "I",
        "a^ʊ" to "W",
        "d^z" to "ʣ",
        "d^ʒ" to "ʤ",
        "e^ɪ" to "A",
        "o^ʊ" to "O",
        "ə^ʊ" to "Q",
        "s^s" to "S",
        "t^s" to "ʦ",
        "t^ʃ" to "ʧ",
        "ɔ^ɪ" to "Y",
    )

    private val FOLD: List<Pair<String, String>> = listOf(
        "\u032a" to "",
        "\u0329" to "",
        "\u030d" to "",
        "\u032f" to "",
        "\u026d" to "l",
        "\u026b" to "l",
        "\u0275" to "\u00f8",
        "\u03b5" to "\u025b",
        "g" to "ɡ",
    )

    /**
     * Lê o `vocab.json` (`{"símbolo": id, ...}`) sem depender de `org.json` Android.
     */
    fun lerVocab(jsonTexto: String): Map<Char, Long> {
        val mapa = LinkedHashMap<Char, Long>()
        var i = jsonTexto.indexOf('"')
        while (i >= 0) {
            val (chave, aposChave) = lerStringJson(jsonTexto, i + 1)
            val doisPontos = jsonTexto.indexOf(':', aposChave)
            if (doisPontos < 0) break
            val (valor, prox) = lerInteiro(jsonTexto, doisPontos + 1)
            if (valor != null && chave.length == 1) {
                mapa[chave[0]] = valor
            }
            i = jsonTexto.indexOf('"', prox)
        }
        return mapa
    }

    private fun lerInteiro(s: String, inicio: Int): Pair<Long?, Int> {
        var i = inicio
        while (i < s.length && s[i].isWhitespace()) i++
        val iniNum = i
        while (i < s.length && (s[i].isDigit() || s[i] == '-')) i++
        val valor = if (i > iniNum) s.substring(iniNum, i).toLongOrNull() else null
        return valor to i
    }

    private fun lerStringJson(s: String, inicio: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = inicio
        while (i < s.length) {
            val c = s[i]
            if (c == '"') return sb.toString() to (i + 1)
            if (c == '\\' && i + 1 < s.length) {
                val (decodificado, passo) = decodificarEscape(s, i + 1)
                sb.append(decodificado)
                i += passo
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString() to i
    }

    private fun decodificarEscape(s: String, idxEscape: Int): Pair<Char, Int> {
        val prox = s[idxEscape]
        return when (prox) {
            '"', '\\', '/' -> prox to 2
            'b' -> '\b' to 2
            'f' -> '\u000c' to 2
            'n' -> '\n' to 2
            'r' -> '\r' to 2
            't' -> '\t' to 2
            'u' -> decodificarUnicode(s, idxEscape + 1)
            else -> prox to 2
        }
    }

    private fun decodificarUnicode(s: String, idxHex: Int): Pair<Char, Int> {
        val fimHex = idxHex + HEX_UNICODE_LEN
        return if (fimHex <= s.length) {
            s.substring(idxHex, fimHex).toInt(RADIX_HEX).toChar() to (2 + HEX_UNICODE_LEN)
        } else {
            'u' to 2
        }
    }

    /**
     * Fatiamento por pontuação do vocabulário para preservar vírgulas e sinais internos
     * (que o espeak-ng costuma omitir no modo `--ipa`).
     */
    fun fonemizarPreservandoPontuacao(texto: String, fonemizarTrecho: (String) -> String): String {
        val saida = StringBuilder()
        val bloco = StringBuilder()
        fun descarregarBloco() {
            val trecho = bloco.toString().trim()
            bloco.clear()
            if (trecho.isEmpty()) return
            val fonemas = normalizarFonemasEspeak(fonemizarTrecho(trecho))
            if (fonemas.isEmpty()) return
            if (saida.isNotEmpty() && saida.last() !in ABERTURA) {
                saida.append(' ')
            }
            saida.append(fonemas)
        }
        for (ch in texto) {
            if (ch in PONTUACAO_VOCAB) {
                descarregarBloco()
                if (ch in ABERTURA && saida.isNotEmpty() && saida.last() != ' ') {
                    saida.append(' ')
                }
                saida.append(ch)
            } else {
                bloco.append(ch)
            }
        }
        descarregarBloco()
        return ESPACOS.replace(saida.toString(), " ").trim()
    }

    /** Normaliza a saída IPA do espeak-ng (`--tie=^`) para o alfabeto do KittenTTS 2. */
    fun normalizarFonemasEspeak(bruto: String, pontuacaoFinal: String = ""): String {
        var ps = bruto.trim()
        for ((antigo, novo) in E2M) {
            ps = ps.replace(antigo, novo)
        }
        ps = ps.replace("^", "").replace("-", "")
        for ((antigo, novo) in FOLD) {
            ps = ps.replace(antigo, novo)
        }
        ps = ESPACOS.replace(ps, " ").trim()
        val pont = pontuacaoFinal.lastOrNull()?.takeIf { it in PONTUACAO_FINAL }
        if (pont != null && (ps.isEmpty() || ps.last() !in PONTUACAO_FINAL)) {
            ps += pont
        }
        return ps
    }

    /** Converte fonemas normalizados em `[0] + ids + [10, 0]`, ou `null` se não houver tokens válidos. */
    fun tokenizar(fonemasNormalizados: String, vocab: Map<Char, Long>): LongArray? {
        if (fonemasNormalizados.isEmpty()) return null
        val ids = ArrayList<Long>(fonemasNormalizados.length + MOLDURA_EXTRA)
        ids.add(0L)
        for (ch in fonemasNormalizados) {
            vocab[ch]?.let(ids::add)
        }
        return if (ids.size <= 1) {
            null
        } else {
            ids.add(END_TOKEN)
            ids.add(0L)
            ids.toLongArray()
        }
    }

    /** Linha do pack de estilo correspondente ao tamanho da sequência de tokens. */
    fun indiceEstilo(totalTokens: Int, linhasEstilo: Int): Int {
        if (linhasEstilo <= 0) return 0
        return (totalTokens - 1).coerceIn(0, linhasEstilo - 1)
    }

    private const val HEX_UNICODE_LEN = 4
    private const val RADIX_HEX = 16
    private const val MOLDURA_EXTRA = 3
}
