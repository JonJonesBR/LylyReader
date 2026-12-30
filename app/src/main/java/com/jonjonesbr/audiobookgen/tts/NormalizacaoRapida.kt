package com.jonjonesbr.audiobookgen.tts

import java.text.Normalizer
import java.util.Locale

/**
 * Caminho rápido em Kotlin para parágrafos de prosa na leitura guiada offline.
 *
 * Evita inicializar o runtime Python (Chaquopy, ~60–100 MB de RAM e latência de cold start)
 * quando o texto não contém dígitos, abreviações ambíguas, siglas, romanos, links ou símbolos
 * que exigem as regras completas de `text_normalizer.py`.
 *
 * Qualquer caso fora do subconjunto seguro devolve `null` e delega integralmente ao Python.
 */
internal object NormalizacaoRapida {

    /**
     * Tenta normalizar [texto] sem acionar o Python.
     * Devolve o texto normalizado (idêntico a `text_normalizer.normalizar`) ou `null` quando o
     * texto exige o normalizador Python completo.
     */
    fun tentarNormalizar(texto: String, semTravessoes: Boolean, idioma: String = "pt"): String? {
        if (texto.isBlank()) return texto
        val nfc = if (Normalizer.isNormalized(texto, Normalizer.Form.NFC)) {
            texto
        } else {
            Normalizer.normalize(texto, Normalizer.Form.NFC)
        }
        val limpo = removerInvisiveis(nfc)
        val lang = idioma.lowercase(Locale.ROOT).take(TAMANHO_CODIGO_IDIOMA)
        return when {
            limpo.isBlank() -> ""
            exigePython(limpo, lang) -> null
            else -> aplicarNormalizacaoSimples(limpo, semTravessoes, lang)
        }
    }

    internal fun exigePython(texto: String, idioma: String = "pt"): Boolean {
        val lang = idioma.lowercase(Locale.ROOT).take(TAMANHO_CODIGO_IDIOMA)
        return contemCaractereProibido(texto) ||
            temTracoOuQuebraComplexa(texto) ||
            temPontoSuspeito(texto, lang) ||
            temMaiusculasOuRomano(texto, lang)
    }
}

private data class AnalisePalavra(
    val todaMaiuscula: Boolean,
    val temMinuscula: Boolean,
    val suspeita: Boolean
)

private const val SIMBOLOS_PYTHON = "&@+=#%$§ºª°™©®_/*~^|<>•·▪◦¼½¾⅐⅑⅒⅓⅔⅕⅖⅗⅘⅙⅚⅛⅜⅝⅞"
private const val TRACOS_VARIADOS = "—–―‒−"
private const val FECHAMENTOS_ANTES_PONTO = ")]}\"'”’»›"
private const val ROMANOS_UNITARIOS = "IVXLCDM"
private const val SOFT_HYPHEN = '\u00ad'
private const val BOM = '\ufeff'
private const val PRIVATE_MARKER = '\uf0fe'
private const val NON_CHAR_FFFE = '\ufffe'
private const val MIN_MAIUSCULAS_SEGUIDAS = 2
private const val TAMANHO_CODIGO_IDIOMA = 2
private const val COMPRIMENTO_RETICENCIAS = 3

private val FAIXA_INVISIVEIS_ZW = '\u200b'..'\u200f'
private val FAIXA_INVISIVEIS_BIDI = '\u202a'..'\u202e'
private val FAIXA_INVISIVEIS_WORD = '\u2060'..'\u2064'
private val FAIXA_INVISIVEIS_ISOLATE = '\u2066'..'\u2069'

private val ABREVIACOES_SEMPRE_PYTHON = setOf(
    "caps", "págs", "vols", "arts", "ed", "eds", "pp",
    "apto", "ex", "exa", "sa", "exmo", "exma", "ilmo", "ilma",
    "séc", "sec", "sécs", "secs", "www"
)

private val ABREVIACOES_PT_RAPIDAS = setOf(
    "dr", "dra", "sr", "sra", "srta", "prof", "profa", "cap",
    "cel", "maj", "ten", "eng", "av", "pç", "pça", "lgo",
    "pág", "vol", "art", "sta", "sto", "etc"
)

private val ABREVIACOES_EN_RAPIDAS = setOf(
    "mr", "mrs", "ms", "dr", "prof", "vs", "etc",
    "st", "ave", "dept", "inc", "ltd", "corp"
)

private val TODAS_ABREVIACOES = ABREVIACOES_SEMPRE_PYTHON + ABREVIACOES_PT_RAPIDAS + ABREVIACOES_EN_RAPIDAS

private val PALAVRAS_SECAO_ROMANO = setOf(
    "chapter", "part", "book", "volume", "section", "act", "scene", "canto",
    "capítulo", "capitulo", "parte", "libro", "tomo", "sección", "seccion", "acto", "escena", "siglo"
)

private fun removerInvisiveis(texto: String): String {
    val ehInvisivel: (Char) -> Boolean = { ch ->
        ch == SOFT_HYPHEN ||
            ch in FAIXA_INVISIVEIS_ZW ||
            ch in FAIXA_INVISIVEIS_BIDI ||
            ch in FAIXA_INVISIVEIS_WORD ||
            ch in FAIXA_INVISIVEIS_ISOLATE ||
            ch == BOM ||
            ch == PRIVATE_MARKER ||
            ch == NON_CHAR_FFFE
    }
    if (!texto.any(ehInvisivel)) return texto
    val sb = StringBuilder(texto.length)
    for (ch in texto) {
        if (!ehInvisivel(ch)) sb.append(ch)
    }
    return sb.toString()
}

private fun contemCaractereProibido(texto: String): Boolean =
    texto.any { ch ->
        ch.isDigit() ||
            ch == '\r' ||
            (ch < ' ' && ch != '\t' && ch != '\n') ||
            ch in SIMBOLOS_PYTHON
    }

private fun temTracoOuQuebraComplexa(texto: String): Boolean {
    if ('-' !in texto && texto.none { it in TRACOS_VARIADOS }) return false
    var temLetraNaLinha = false
    var temTracoNaLinha = false
    var complexo = false
    var i = 0
    while (i < texto.length && !complexo) {
        val ch = texto[i]
        when {
            ch == '\n' -> {
                complexo = temTracoNaLinha && !temLetraNaLinha
                temLetraNaLinha = false
                temTracoNaLinha = false
            }
            ch in TRACOS_VARIADOS -> {
                temTracoNaLinha = true
                complexo = i + 1 < texto.length && texto[i + 1] in TRACOS_VARIADOS
            }
            ch == '-' -> {
                temTracoNaLinha = true
                complexo = ehHifenProibido(texto, i)
            }
            ch.isLetter() -> temLetraNaLinha = true
        }
        i++
    }
    return complexo || (temTracoNaLinha && !temLetraNaLinha)
}

private fun ehHifenProibido(texto: String, pos: Int): Boolean {
    val ultimo = texto.lastIndex
    val anterior = if (pos > 0) texto[pos - 1] else '\u0000'
    val proximo = if (pos < ultimo) texto[pos + 1] else '\u0000'
    val proibido = pos == ultimo || anterior == '-' || proximo == '-' || proximo == '\n'
    if (!proibido) return false
    var j = pos + 1
    while (j < texto.length && (texto[j] == ' ' || texto[j] == '\t')) j++
    val temQuebra = pos > 0 && texto[pos - 1].isLowerCase() && j < texto.length && texto[j] == '\n'
    if (temQuebra) {
        j++
        while (j < texto.length && (texto[j] == ' ' || texto[j] == '\t')) j++
    }
    return !(temQuebra && j < texto.length && texto[j].isLowerCase())
}

private fun temPontoSuspeito(texto: String, lang: String): Boolean {
    var suspeito = false
    var i = texto.indexOf('.')
    while (i >= 0 && !suspeito) {
        val ehRet = i + 2 < texto.length &&
            texto[i + 1] == '.' &&
            texto[i + 2] == '.' &&
            (i + COMPRIMENTO_RETICENCIAS >= texto.length || texto[i + COMPRIMENTO_RETICENCIAS] != '.')
        val pontoDuplo = i + 1 < texto.length && texto[i + 1] == '.' && !ehRet
        var inicio = i
        while (inicio > 0 && texto[inicio - 1].isLetter()) inicio--
        val tamanho = i - inicio
        val aposFechamento = tamanho == 0 && i > 0 && texto[i - 1] in FECHAMENTOS_ANTES_PONTO
        val palavra = texto.substring(inicio, i).lowercase(Locale.ROOT)
        val abrevBloqueada = palavra in ABREVIACOES_SEMPRE_PYTHON || when (lang) {
            "pt" -> palavra in ABREVIACOES_EN_RAPIDAS && palavra !in ABREVIACOES_PT_RAPIDAS
            "en" -> palavra in ABREVIACOES_PT_RAPIDAS && palavra !in ABREVIACOES_EN_RAPIDAS
            else -> palavra in TODAS_ABREVIACOES
        }
        suspeito = pontoDuplo || (tamanho <= 1 && !aposFechamento) || abrevBloqueada
        i = texto.indexOf('.', i + if (ehRet) COMPRIMENTO_RETICENCIAS else 1)
    }
    return suspeito
}

private fun temMaiusculasOuRomano(texto: String, lang: String): Boolean {
    var temMinuscula = false
    var anteriorMaiuscula = false
    var palavraAnterior = ""
    var suspeito = false
    var i = 0
    while (i < texto.length && !suspeito) {
        if (!texto[i].isLetter()) {
            i++
            continue
        }
        val inicio = i
        var fim = i
        while (fim < texto.length && texto[fim].isLetter()) fim++
        val permitirPronomeI = lang == "en" && palavraAnterior !in PALAVRAS_SECAO_ROMANO
        val analise = analisarPalavra(texto, inicio, fim, permitirPronomeI)
        if (analise.temMinuscula) temMinuscula = true
        suspeito = analise.suspeita || (analise.todaMaiuscula && anteriorMaiuscula)
        anteriorMaiuscula = analise.todaMaiuscula
        palavraAnterior = texto.substring(inicio, fim).lowercase(Locale.ROOT)
        i = fim
    }
    return suspeito || !temMinuscula
}

private fun analisarPalavra(
    texto: String,
    inicio: Int,
    fim: Int,
    permitirPronomeI: Boolean
): AnalisePalavra {
    var todaMaiuscula = true
    var temMinuscula = false
    var seguidas = 0
    var temDuasMaiusculas = false
    for (k in inicio until fim) {
        val ch = texto[k]
        if (ch.isUpperCase()) {
            seguidas++
            if (seguidas >= MIN_MAIUSCULAS_SEGUIDAS) temDuasMaiusculas = true
        } else {
            seguidas = 0
            todaMaiuscula = false
            if (ch.isLowerCase()) temMinuscula = true
        }
    }
    val letraUnica = todaMaiuscula && (fim - inicio) == 1
    val ch = texto[inicio]
    val romanoUnitario = letraUnica && ch in ROMANOS_UNITARIOS && !(permitirPronomeI && ch == 'I')
    return AnalisePalavra(todaMaiuscula, temMinuscula, temDuasMaiusculas || romanoUnitario)
}
