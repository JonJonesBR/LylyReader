package com.jonjonesbr.audiobookgen.tts

import java.text.Normalizer
import java.util.Locale

/**
 * Caminho rápido em Kotlin para parágrafos de prosa simples na leitura guiada offline.
 *
 * Evita inicializar o runtime Python (Chaquopy, ~60–100 MB de RAM e latência de cold start)
 * quando o texto não contém dígitos, abreviações, siglas, romanos, links, quebras de linha ou
 * símbolos que exigem as regras completas de `text_normalizer.py`.
 *
 * Qualquer caso fora do subconjunto seguro devolve `null` e delega integralmente ao Python.
 */
internal object NormalizacaoRapida {

    private const val SIMBOLOS_PYTHON = "&@+=#%$§ºª°™©®_/*~^|<>…–―‒−•·▪◦"
    private const val PARENTESES = "()[]{}"
    private const val ROMANOS_UNITARIOS = "IVXLCDM"
    private const val TRAVESSAO = '\u2014'
    private const val NBSP = '\u00a0'
    private const val NNBSP = '\u202f'
    private const val ASPAS_DUPLAS_ABRE = '\u201c'
    private const val ASPAS_DUPLAS_FECHA = '\u201d'
    private const val ASPAS_SIMPLES_ABRE = '\u2018'
    private const val ASPAS_SIMPLES_FECHA = '\u2019'
    private const val SOFT_HYPHEN = '\u00ad'
    private const val BOM = '\ufeff'
    private const val PRIVATE_MARKER = '\uf0fe'
    private const val NON_CHAR_FFFE = '\ufffe'
    private const val MIN_MAIUSCULAS_SEGUIDAS = 2

    private val FAIXA_INVISIVEIS_ZW = '\u200b'..'\u200f'
    private val FAIXA_INVISIVEIS_BIDI = '\u202a'..'\u202e'
    private val FAIXA_INVISIVEIS_WORD = '\u2060'..'\u2064'
    private val FAIXA_INVISIVEIS_ISOLATE = '\u2066'..'\u2069'

    private val ABREVIACOES_COM_PONTO = setOf(
        "dr", "dra", "sr", "sra", "srta", "prof", "profa", "cap", "caps",
        "cel", "maj", "ten", "eng", "av", "pç", "pça", "lgo", "pág", "págs",
        "vol", "vols", "art", "arts", "sta", "sto", "etc", "ed", "eds", "pp",
        "apto", "ex", "exa", "sa", "exmo", "exma", "ilmo", "ilma",
        "séc", "sec", "sécs", "secs", "inc",
        "mr", "mrs", "ms", "vs", "st", "ave", "dept", "ltd", "corp", "www"
    )

    private val REGEX_ESPACO_ANTES_PONTUACAO = Regex("[ \\t]+([,.;:!?])")
    private val REGEX_PONTUACAO_FORTE_COLADA = Regex("([!?;:])(?=[^\\s])")
    private val REGEX_TRAVESSAO = Regex("[ \\t]*\\u2014[ \\t]*")
    private val REGEX_ESPACOS_HORIZONTAIS = Regex("[ \\t]{2,}")
    private val REGEX_TRAVESSAO_INICIO = Regex("^[ \\t]*\\u2014[ \\t]*")
    private val REGEX_TRAVESSAO_FIM = Regex("[ \\t]*\\u2014[ \\t]*$")
    private val REGEX_VIRGULAS_DUPLAS = Regex(",[ \\t]*,")
    private val REGEX_VIRGULA_ANTES_FIM = Regex(",[ \\t]*([.!?])")
    private val REGEX_PONTUACAO_COLADA = Regex("([,.;:!?])(?=[^\\s])")
    private val REGEX_ESPACOS = Regex("\\s+")

    /**
     * Tenta normalizar [texto] sem acionar o Python.
     * Devolve o texto normalizado (idêntico a `text_normalizer.normalizar`) ou `null` quando o
     * texto exige o normalizador Python completo.
     */
    fun tentarNormalizar(texto: String, semTravessoes: Boolean): String? {
        if (texto.isBlank()) return texto
        val nfc = if (Normalizer.isNormalized(texto, Normalizer.Form.NFC)) {
            texto
        } else {
            Normalizer.normalize(texto, Normalizer.Form.NFC)
        }
        return if (exigePython(nfc, semTravessoes)) null else aplicarNormalizacaoSimples(nfc, semTravessoes)
    }

    internal fun exigePython(texto: String, semTravessoes: Boolean): Boolean =
        contemCaractereEspecial(texto, semTravessoes) ||
            temHifenDeDialogoOuQuebra(texto) ||
            temPontoSuspeito(texto) ||
            temMaiusculasOuRomano(texto)

    private fun contemCaractereEspecial(texto: String, semTravessoes: Boolean): Boolean =
        texto.any { ch ->
            ch.isDigit() ||
                ch == '\n' ||
                ch == '\r' ||
                ehInvisivelOuControle(ch) ||
                ch in SIMBOLOS_PYTHON ||
                (semTravessoes && ch in PARENTESES)
        }

    private fun ehInvisivelOuControle(ch: Char): Boolean =
        (ch < ' ' && ch != '\t') ||
            ch == SOFT_HYPHEN ||
            ch in FAIXA_INVISIVEIS_ZW ||
            ch in FAIXA_INVISIVEIS_BIDI ||
            ch in FAIXA_INVISIVEIS_WORD ||
            ch in FAIXA_INVISIVEIS_ISOLATE ||
            ch == BOM ||
            ch == PRIVATE_MARKER ||
            ch == NON_CHAR_FFFE

    private fun temHifenDeDialogoOuQuebra(texto: String): Boolean {
        val ultimo = texto.lastIndex
        var suspeito = false
        for (i in texto.indices) {
            if (texto[i] != '-') continue
            val borda = i == 0 || i == ultimo
            val vizinhoInvalido = borda ||
                texto[i - 1].isWhitespace() ||
                texto[i + 1].isWhitespace() ||
                texto[i - 1] == '-' ||
                texto[i + 1] == '-'
            if (vizinhoInvalido) {
                suspeito = true
                break
            }
        }
        return suspeito
    }

    private fun temPontoSuspeito(texto: String): Boolean {
        var suspeito = false
        var i = texto.indexOf('.')
        while (i >= 0 && !suspeito) {
            val proximoPonto = i + 1 < texto.length && texto[i + 1] == '.'
            val inicioPalavra = inicioPalavraAntes(texto, i)
            val tamanho = i - inicioPalavra
            suspeito = proximoPonto ||
                tamanho <= 1 ||
                texto.substring(inicioPalavra, i).lowercase(Locale.ROOT) in ABREVIACOES_COM_PONTO
            i = texto.indexOf('.', i + 1)
        }
        return suspeito
    }

    private fun inicioPalavraAntes(texto: String, posPonto: Int): Int {
        var inicio = posPonto
        while (inicio > 0 && texto[inicio - 1].isLetter()) inicio--
        return inicio
    }

    private fun temMaiusculasOuRomano(texto: String): Boolean {
        var temMinuscula = false
        var anteriorMaiuscula = false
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
            val analise = analisarPalavra(texto, inicio, fim)
            if (analise.temMinuscula) temMinuscula = true
            suspeito = analise.suspeita || (analise.todaMaiuscula && anteriorMaiuscula)
            anteriorMaiuscula = analise.todaMaiuscula
            i = fim
        }
        return suspeito || !temMinuscula
    }

    private data class AnalisePalavra(
        val todaMaiuscula: Boolean,
        val temMinuscula: Boolean,
        val suspeita: Boolean
    )

    private fun analisarPalavra(texto: String, inicio: Int, fim: Int): AnalisePalavra {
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
        val romanoUnitario = todaMaiuscula && (fim - inicio) == 1 && texto[inicio] in ROMANOS_UNITARIOS
        return AnalisePalavra(todaMaiuscula, temMinuscula, temDuasMaiusculas || romanoUnitario)
    }

    private fun aplicarNormalizacaoSimples(nfc: String, semTravessoes: Boolean): String {
        var t = nfc
            .replace(NBSP, ' ')
            .replace(NNBSP, ' ')
            .replace(ASPAS_DUPLAS_ABRE, '"')
            .replace(ASPAS_DUPLAS_FECHA, '"')
            .replace(ASPAS_SIMPLES_ABRE, '\'')
            .replace(ASPAS_SIMPLES_FECHA, '\'')
        t = REGEX_ESPACO_ANTES_PONTUACAO.replace(t, "$1")
        t = REGEX_PONTUACAO_FORTE_COLADA.replace(t, "$1 ")
        if (TRAVESSAO in t) {
            t = REGEX_TRAVESSAO.replace(t, " $TRAVESSAO ")
        }
        t = REGEX_ESPACOS_HORIZONTAIS.replace(t, " ").trim()
        if (semTravessoes) {
            t = removerTravessoesSimples(t)
        }
        t = REGEX_ESPACO_ANTES_PONTUACAO.replace(t, "$1")
        t = REGEX_PONTUACAO_COLADA.replace(t, "$1 ")
        return REGEX_ESPACOS.replace(t, " ").trim()
    }

    private fun removerTravessoesSimples(texto: String): String {
        var t = texto
        if (TRAVESSAO in t) {
            t = REGEX_TRAVESSAO_INICIO.replace(t, "")
            t = REGEX_TRAVESSAO_FIM.replace(t, "")
            t = REGEX_TRAVESSAO.replace(t, ", ")
            t = REGEX_VIRGULAS_DUPLAS.replace(t, ",")
            t = REGEX_VIRGULA_ANTES_FIM.replace(t, "$1")
        }
        t = t.trim()
        return if (t.any { it.isLetterOrDigit() }) t else ""
    }
}
