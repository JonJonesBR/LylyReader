// Porte fiel do dizione-ptbr (tabelas de regras do Python): estruturar diferente arriscaria divergir do original.
// A fidelidade é garantida pelo DizionePtbrTest contra as saídas de referência.
@file:Suppress("MagicNumber", "MaxLineLength", "ReturnCount", "TooManyFunctions")

package com.jonjonesbr.audiobookgen.tts

import java.math.BigInteger

/**
 * Normalização do texto antes do fonemizador (números, moedas, horas, datas, abreviações).
 * Porte de `normalize.py` do dizione-ptbr (Apache-2.0): mesmas regex, mesma ordem de substituições.
 * O `\b` do Python é Unicode (letras e números com acento contam como palavra), então aqui ele vira lookaround
 * explícito com `\p{L}\p{N}_`; o `\d` vira `\p{Nd}` e o `\s` vira a lista de espaços do `str.isspace()`.
 */
internal object DizioneNormalizacao {

    private val UNIDADES = listOf(
        "zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze",
        "treze", "quatorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove",
    )
    private val DEZENAS = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa")
    private val CENTENAS = listOf(
        "", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos",
        "novecentos",
    )
    private val FEMININOS = mapOf("um" to "uma", "dois" to "duas")
    private val MESES = listOf(
        "janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro",
        "novembro", "dezembro",
    )
    private val ORDINAIS = mapOf(
        1 to "primeiro", 2 to "segundo", 3 to "terceiro", 4 to "quarto", 5 to "quinto", 6 to "sexto", 7 to "sétimo",
        8 to "oitavo", 9 to "nono", 10 to "décimo", 20 to "vigésimo", 30 to "trigésimo", 40 to "quadragésimo",
        50 to "quinquagésimo", 60 to "sexagésimo", 70 to "septuagésimo", 80 to "octogésimo", 90 to "nonagésimo",
        100 to "centésimo",
    )
    private val ABREVIACOES = mapOf(
        "dr" to "doutor", "dra" to "doutora", "sr" to "senhor", "sra" to "senhora", "srta" to "senhorita",
        "prof" to "professor", "profa" to "professora", "av" to "avenida", "tel" to "telefone", "etc" to "etcétera",
        "obs" to "observação", "vc" to "você", "vcs" to "vocês", "pq" to "porque", "tb" to "também",
        "tbm" to "também", "blz" to "beleza", "msg" to "mensagem", "obg" to "obrigado", "td" to "tudo",
        "hj" to "hoje", "q" to "que", "ñ" to "não",
    )
    private val TRILHAO: BigInteger = BigInteger.TEN.pow(12)

    // Substantivos femininos que pedem "uma/duas/duzentas" antes deles ("21 horas" -> "vinte e uma horas").
    private const val SUBSTANTIVOS_FEMININOS =
        "horas?|semanas?|vez|vezes|pessoas?|casas?|coisas?|mulheres|mulher|meninas?|cadeiras?|páginas?|partes?|" +
            "crianças?|famílias?|aulas?"

    // Equivalente a `\b` do Python: antes e depois de um caractere de palavra Unicode.
    private const val PALAVRA = "[\\p{L}\\p{N}_]"
    private const val ANTES = "(?<!$PALAVRA)"
    private const val DEPOIS = "(?!$PALAVRA)"

    private val MOEDA = Regex("R\\$[${PyTexto.ESPACOS}]*(\\p{Nd}{1,3}(?:\\.\\p{Nd}{3})+|\\p{Nd}+)(?:,(\\p{Nd}{1,2}))?")
    private val PERCENTUAL = Regex("(\\p{Nd}{1,3}(?:\\.\\p{Nd}{3})+|\\p{Nd}+)(?:,(\\p{Nd}+))?[${PyTexto.ESPACOS}]*%")
    private val DATA = Regex("$ANTES(\\p{Nd}{1,2})/(\\p{Nd}{1,2})(?:/(\\p{Nd}{4}|\\p{Nd}{2}))?$DEPOIS")
    private val HORA = Regex("$ANTES(\\p{Nd}{1,2})(?:h|:)(\\p{Nd}{2})?(?!\\p{Nd})")
    private val ORDINAL = Regex("$ANTES(\\p{Nd}+)[${PyTexto.ESPACOS}]?([\\u00BA\\u00AA])")
    private val DECIMAL = Regex("(\\p{Nd}{1,3}(?:\\.\\p{Nd}{3})+|\\p{Nd}+),(\\p{Nd}+)")
    private val FEMININO = Regex(
        "$ANTES(\\p{Nd}{1,3}(?:\\.\\p{Nd}{3})*|\\p{Nd}+)([${PyTexto.ESPACOS}]+)($SUBSTANTIVOS_FEMININOS)$DEPOIS",
    )
    private val NUMERO = Regex("\\p{Nd}{1,3}(?:\\.\\p{Nd}{3})+|\\p{Nd}+")
    private val ABREVIACAO = Regex("$ANTES([A-Za-z\\u00F1]{1,5})$DEPOIS\\.?")
    private val ESPACO_DE_TAB = Regex("[ \\t]+")

    /** Texto com números, moedas, horas, datas e abreviações escritos por extenso. */
    fun normalize(texto: String): String {
        var t = MOEDA.replace(texto) { dinheiro(it) }
        t = PERCENTUAL.replace(t) { percentual(it) }
        t = DATA.replace(t) { data(it) }
        t = HORA.replace(t) { hora(it) }
        t = ORDINAL.replace(t) { ordinal(it) }
        t = DECIMAL.replace(t) { "${numberToWords(inteiro(it.groupValues[1]))} vírgula ${decimal(it.groupValues[2])}" }
        // "21 horas" -> "vinte e uma horas": o feminino vem antes do número geral.
        t = FEMININO.replace(t) { numberToWords(inteiro(it.groupValues[1]), true) + it.groupValues[2] + it.groupValues[3] }
        t = NUMERO.replace(t) { numberToWords(inteiro(it.value)) }
        t = ABREVIACAO.replace(t) { abreviatura(it) }
        return PyTexto.strip(ESPACO_DE_TAB.replace(t, " "))
    }

    /** Cardinal por extenso, de 0 a qualquer tamanho (acima de um trilhão, dígito a dígito). */
    fun numberToWords(n: BigInteger, feminino: Boolean = false): String {
        if (n.signum() < 0) return "menos " + numberToWords(n.negate(), feminino)
        if (n.signum() == 0) return "zero"
        if (n >= TRILHAO) return n.toString().map { porInt(it - '0', false) }.joinToString(" ")
        return porExtenso(n.toLong(), feminino)
    }

    private fun porExtenso(n: Long, feminino: Boolean): String {
        val escalas = listOf(
            Triple(1_000_000_000L, "bilhão", "bilhões"),
            Triple(1_000_000L, "milhão", "milhões"),
            Triple(1_000L, "mil", "mil"),
        )
        val partes = mutableListOf<Pair<String, Long>>()
        var resto = n
        for ((valor, singular, plural) in escalas) {
            val grupo = resto / valor
            resto %= valor
            if (grupo == 0L) continue
            val g = grupo.toInt()
            val texto = when {
                valor == 1_000L -> if (g == 1) "mil" else ajustarFeminino(ateNovecentos(g), feminino) + " mil"
                else -> "${ateNovecentos(g)} ${if (g == 1) singular else plural}"
            }
            partes.add(texto to grupo)
        }
        if (resto != 0L) partes.add(ajustarFeminino(ateNovecentos(resto.toInt()), feminino) to resto)
        var out = partes[0].first
        partes.drop(1).forEachIndexed { j, (txt, g) ->
            val ultimo = j == partes.size - 2
            out += (if (ultimo && (g < 100 || g % 100 == 0L)) " e " else " ") + txt
        }
        return out
    }

    private fun ateNovecentos(n: Int): String = when {
        n < 20 -> UNIDADES[n]
        n < 100 -> DEZENAS[n / 10] + (if (n % 10 != 0) " e ${UNIDADES[n % 10]}" else "")
        n == 100 -> "cem"
        else -> CENTENAS[n / 100] + (if (n % 100 != 0) " e ${ateNovecentos(n % 100)}" else "")
    }

    private fun ajustarFeminino(palavras: String, feminino: Boolean): String {
        if (!feminino) return palavras
        return palavras.split(" ").joinToString(" ") { w ->
            val f = FEMININOS[w] ?: w
            if (f.endsWith("entos") && f != "cento") f.dropLast(2) + "as" else f
        }
    }

    private fun porInt(n: Int, feminino: Boolean): String = numberToWords(BigInteger.valueOf(n.toLong()), feminino)

    private fun decimal(frac: String): String =
        if (frac.startsWith("0") || frac.length > 3) {
            frac.map { porInt(Character.digit(it, 10), false) }.joinToString(" ")
        } else {
            numberToWords(inteiro(frac))
        }

    private fun dinheiro(m: MatchResult): String {
        val reais = inteiro(m.groupValues[1])
        val centavos = PyTexto.inteiro(m.groupValues[2].ifEmpty { "0" }.padEnd(2, '0').take(2)).toInt()
        val partes = mutableListOf<String>()
        if (reais.signum() != 0) {
            partes.add("${numberToWords(reais)} ${if (reais == BigInteger.ONE) "real" else "reais"}")
        }
        if (centavos != 0) {
            partes.add("${porInt(centavos, false)} ${if (centavos == 1) "centavo" else "centavos"}")
        }
        return partes.joinToString(" e ").ifEmpty { "zero reais" }
    }

    private fun percentual(m: MatchResult): String {
        val n = numberToWords(inteiro(m.groupValues[1]))
        val virgula = m.groupValues[2]
        return "$n${if (virgula.isNotEmpty()) " vírgula ${decimal(virgula)}" else ""} por cento"
    }

    private fun hora(m: MatchResult): String {
        val h = inteiro(m.groupValues[1]).toInt()
        val minutos = if (m.groupValues[2].isEmpty()) 0 else inteiro(m.groupValues[2]).toInt()
        if (h > 24 || minutos > 59) return m.value
        var out = "${porInt(h, true)} ${if (h == 1) "hora" else "horas"}"
        if (minutos != 0) out += " e ${porInt(minutos, false)} ${if (minutos == 1) "minuto" else "minutos"}"
        return out
    }

    private fun data(m: MatchResult): String {
        val d = inteiro(m.groupValues[1]).toInt()
        val mes = inteiro(m.groupValues[2]).toInt()
        if (d !in 1..31 || mes !in 1..12) return m.value
        val dia = if (d == 1) "primeiro" else porInt(d, false)
        var out = "$dia de ${MESES[mes - 1]}"
        if (m.groupValues[3].isNotEmpty()) {
            var ano = inteiro(m.groupValues[3]).toInt()
            if (ano < 100) ano += 2000
            out += " de ${porInt(ano, false)}"
        }
        return out
    }

    private fun ordinal(m: MatchResult): String {
        val n = inteiro(m.groupValues[1])
        val fem = m.groupValues[2] == "ª" || m.groupValues[2] == "a"
        val k = if (n.bitLength() < 31) n.toInt() else -1
        val w = ORDINAIS[k] ?: composto(k) ?: return m.value
        if (!fem) return w
        return w.split(" ").joinToString(" ") { if (it.endsWith("o")) it.dropLast(1) + "a" else it }
    }

    /** Ordinal composto de 11 a 99 ("vigésimo primeiro"), como no Python. */
    private fun composto(k: Int): String? {
        if (k !in 11..99 || k % 10 == 0) return null
        val dezena = ORDINAIS[k / 10 * 10] ?: return null
        val unidade = ORDINAIS[k % 10] ?: return null
        return "$dezena $unidade"
    }

    private fun abreviatura(m: MatchResult): String {
        val original = m.groupValues[1]
        val rep = ABREVIACOES[original.lowercase()] ?: return m.value
        return if (original[0].isUpperCase() && original.length > 1) {
            rep.substring(0, 1).uppercase() + rep.substring(1)
        } else {
            rep
        }
    }

    private fun inteiro(s: String): BigInteger = PyTexto.inteiro(s)
}

/**
 * Equivalentes exatos das funções do Python usadas pelo porte: `str.isspace()`, `str.strip()`, `str.split()`,
 * `str.isalpha()`, `str.isascii()` e `int()` com dígitos Unicode.
 */
internal object PyTexto {

    /** Lista de espaços de `\s` do Python (mesmo conjunto de `str.isspace()`), pronta para uma classe de regex. */
    const val ESPACOS =
        "\\t\\n\\u000B\\f\\r\\u001C-\\u001F \\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000"

    fun ehEspaco(c: Char): Boolean {
        val k = c.code
        return k in 0x09..0x0D || k in 0x1C..0x20 || k == 0x85 || k == 0xA0 || k == 0x1680 ||
            k in 0x2000..0x200A || k == 0x2028 || k == 0x2029 || k == 0x202F || k == 0x205F || k == 0x3000
    }

    fun ehEspacos(s: String): Boolean = s.isNotEmpty() && s.all { ehEspaco(it) }

    fun strip(s: String): String = s.trim { ehEspaco(it) }

    fun dividirEspacos(s: String): List<String> = s.split(Regex("[$ESPACOS]+")).filter { it.isNotEmpty() }

    fun ehAlfa(s: String): Boolean = s.isNotEmpty() && s.codePoints().allMatch { Character.isLetter(it) }

    fun ehAscii(s: String): Boolean = s.all { it.code < 128 }

    fun ehAsciiAlfa(s: String): Boolean = ehAscii(s) && s.isNotEmpty() && s.all { it in 'A'..'Z' || it in 'a'..'z' }

    /** `int(s)` do Python para uma sequência de dígitos (ignora os pontos de milhar). */
    fun inteiro(s: String): BigInteger {
        val digitos = StringBuilder()
        for (c in s) if (c != '.') digitos.append(Character.digit(c, 10))
        return BigInteger(digitos.toString())
    }
}
