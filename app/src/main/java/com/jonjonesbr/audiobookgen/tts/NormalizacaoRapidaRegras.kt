package com.jonjonesbr.audiobookgen.tts

/**
 * Regras de transformação do caminho rápido em Kotlin ([NormalizacaoRapida]).
 *
 * Mantém paridade caractere a caractere com `text_normalizer.py` para o subconjunto de texto
 * sem números, siglas, romanos ou símbolos complexos.
 */
internal fun aplicarNormalizacaoSimples(
    limpo: String,
    semTravessoes: Boolean,
    lang: String
): String {
    var t = sanitizarSimples(limpo)
    if (semTravessoes) {
        t = removerTravessoesSimples(t)
        t = parentesesPorPausa(t)
    }
    if ('.' in t) {
        t = when (lang) {
            "pt" -> expandirAbreviacoesPt(t)
            "en" -> expandirAbreviacoesEn(t)
            else -> t
        }
    }
    t = REGEX_ESPACO_FINAL_ANTES_PONTUACAO.replace(t, "$1")
    t = REGEX_PONTUACAO_COLADA.replace(t, "$1 ")
    return REGEX_ESPACOS.replace(t, " ").trim()
}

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
private val REGEX_QUEBRA_HIFEN_MINUSCULA = Regex("""-[ \t]*\n[ \t]*\p{Ll}""")

internal fun ehQuebraHifenizadaSimples(texto: String, pos: Int): Boolean =
    pos > 0 && texto[pos - 1].isLowerCase() &&
        REGEX_QUEBRA_HIFEN_MINUSCULA.find(texto, pos)?.range?.first == pos

internal fun ehAbreviacaoBloqueada(palavra: String, lang: String): Boolean =
    palavra in ABREVIACOES_SEMPRE_PYTHON || when (lang) {
        "pt" -> palavra in ABREVIACOES_EN_RAPIDAS && palavra !in ABREVIACOES_PT_RAPIDAS
        "en" -> palavra in ABREVIACOES_PT_RAPIDAS && palavra !in ABREVIACOES_EN_RAPIDAS
        else -> palavra in TODAS_ABREVIACOES
    }

internal fun ehReticenciasExatas(texto: String, pos: Int): Boolean =
    texto.startsWith("...", pos) &&
        (pos + COMPRIMENTO_RETICENCIAS >= texto.length || texto[pos + COMPRIMENTO_RETICENCIAS] != '.')

private const val COMPRIMENTO_RETICENCIAS = 3
private const val TRAVESSAO = '\u2014'
private const val MEIA_RISCA = '\u2013'
private const val NBSP = '\u00a0'
private const val NNBSP = '\u202f'
private const val ASPAS_DUPLAS_ABRE = '\u201c'
private const val ASPAS_DUPLAS_FECHA = '\u201d'
private const val ASPAS_SIMPLES_ABRE = '\u2018'
private const val ASPAS_SIMPLES_FECHA = '\u2019'

// Mantém a pontuação junto das aspas finais e preserva "?!", como em text_normalizer.py.
private const val SEM_FECHAMENTO = """(?![!?»›)\]]|["'](?![\p{L}\p{N}_]))"""
private const val INICIO_PALAVRA = """(?<![\p{L}\p{N}_])"""
private const val CLASSE_TRACOS = """[\u2014\u2013\u2015\u2012\u2212]"""

private val REGEX_ESPACO_ANTES_PONTUACAO = Regex("[ \\t]+([,.;:!?])")
private val REGEX_ESPACO_FINAL_ANTES_PONTUACAO = Regex("\\s+([,.;:!?])")
private val REGEX_PONTUACAO_FORTE_COLADA = Regex("""([;:!?])$SEM_FECHAMENTO(?=\S)""")
private val REGEX_TRAVESSAO_OU_MEIA_RISCA = Regex("[ \\t]*[\\u2013\\u2014][ \\t]*")
private val REGEX_QUEBRA_HIFENIZADA = Regex("""(?<=[\p{L}\p{N}_])-[ \t]*\n[ \t]*(?=[\p{L}\p{N}_])""")
private val REGEX_QUEBRA_ENTRE_PALAVRAS = Regex("""(?<=[\p{L}\p{N}_])[ \t]*\n[ \t]*(?=[\p{L}\p{N}_])""")
private val REGEX_ESPACO_ANTES_QUEBRA = Regex("[ \\t]+\\n")
private val REGEX_QUEBRAS_EXCEDENTES = Regex("\\n{3,}")
private val REGEX_RETICENCIAS = Regex("""(?<!\.)\.{3}(?!\.)""")
private val REGEX_ESPACOS_HORIZONTAIS = Regex("[ \\t]{2,}")

private val REGEX_TRACO_INICIO = Regex("^[ \\t]*$CLASSE_TRACOS[ \\t]*", RegexOption.MULTILINE)
private val REGEX_TRACO_FIM = Regex("[ \\t]*$CLASSE_TRACOS[ \\t]*$", RegexOption.MULTILINE)
private val REGEX_FALA_PONTUADA = Regex("""([.!?…]["'»›]*)(?:[ \t]*$CLASSE_TRACOS[ \t]*|[ \t]+-[ \t]+)""")
private val REGEX_TRACO_MEIO = Regex("[ \\t]*$CLASSE_TRACOS[ \\t]*")
private val REGEX_PONTUACAO_HIFEN = Regex("([:;,])[ \\t]+-[ \\t]")
private val REGEX_HIFEN_TRAVESSAO = Regex("[ \\t]-[ \\t]")
private val REGEX_VIRGULAS_DUPLAS = Regex(",[ \\t]*,")
private val REGEX_VIRGULA_ANTES_FIM = Regex(",[ \\t]*([.!?…])")
private val REGEX_ABERTURA_POCKET = Regex("""^[\s\-–—―‒−…]+(?=\S)""", RegexOption.MULTILINE)

private val REGEX_TEM_PARENTESES = Regex("""[()\[\]{}]""")
private val REGEX_ABRE_PARENTESES = Regex("""[ \t]*[(\[{][ \t]*""")
private val REGEX_FECHA_PARENTESES = Regex("""[ \t]*[)\]}][ \t]*""")
private val REGEX_VIRGULAS_REPETIDAS = Regex("""[ \t]*,(?:[ \t]*,)+""")
private val REGEX_VIRGULA_INICIO_LINHA = Regex("""^[ \t,]+""", RegexOption.MULTILINE)
private val REGEX_VIRGULA_ANTES_PONTUACAO_OU_FIM = Regex(
    """[ \t]*,[ \t]*(?=[.!?…:;]|$)""",
    RegexOption.MULTILINE
)

private val REGEX_PONTUACAO_COLADA = Regex("""([,;:.!?])$SEM_FECHAMENTO(?=\S)""")
private val REGEX_ESPACOS = Regex("\\s+")

private val REGEX_ETC_FIM_PT = Regex("""$INICIO_PALAVRA[Ee]tc\.(?=\s*$|\s+[A-ZÀ-Ú"“—])""", RegexOption.MULTILINE)
private val REGEX_ETC_MEIO_PT = Regex("""$INICIO_PALAVRA[Ee]tc\.""")

private val SUBS_ABREVIACOES_PT: List<Pair<Regex, String>> = listOf(
    Regex("""${INICIO_PALAVRA}Dr\.\s+""", RegexOption.IGNORE_CASE) to "doutor ",
    Regex("""${INICIO_PALAVRA}Dra\.\s+""", RegexOption.IGNORE_CASE) to "doutora ",
    Regex("""${INICIO_PALAVRA}Sr\.\s+""", RegexOption.IGNORE_CASE) to "senhor ",
    Regex("""${INICIO_PALAVRA}Sra\.\s+""", RegexOption.IGNORE_CASE) to "senhora ",
    Regex("""${INICIO_PALAVRA}Srta\.\s+""", RegexOption.IGNORE_CASE) to "senhorita ",
    Regex("""${INICIO_PALAVRA}Prof\.\s+""", RegexOption.IGNORE_CASE) to "professor ",
    Regex("""${INICIO_PALAVRA}Profa\.\s+""", RegexOption.IGNORE_CASE) to "professora ",
    Regex("""${INICIO_PALAVRA}Cap\.\s+""", RegexOption.IGNORE_CASE) to "capitão ",
    Regex("""${INICIO_PALAVRA}Cel\.\s+""", RegexOption.IGNORE_CASE) to "coronel ",
    Regex("""${INICIO_PALAVRA}Maj\.\s+""", RegexOption.IGNORE_CASE) to "major ",
    Regex("""${INICIO_PALAVRA}Ten\.\s+""", RegexOption.IGNORE_CASE) to "tenente ",
    Regex("""${INICIO_PALAVRA}Eng\.\s+""", RegexOption.IGNORE_CASE) to "engenheiro ",
    Regex("""${INICIO_PALAVRA}Av\.\s+""", RegexOption.IGNORE_CASE) to "avenida ",
    Regex("""${INICIO_PALAVRA}Pç(a)?\.\s+""", RegexOption.IGNORE_CASE) to "praça ",
    Regex("""${INICIO_PALAVRA}Lgo\.\s+""", RegexOption.IGNORE_CASE) to "largo ",
    Regex("""${INICIO_PALAVRA}Pág\.\s+""", RegexOption.IGNORE_CASE) to "página ",
    Regex("""${INICIO_PALAVRA}Vol\.\s+""", RegexOption.IGNORE_CASE) to "volume ",
    Regex("""${INICIO_PALAVRA}Art\.\s+""", RegexOption.IGNORE_CASE) to "artigo ",
    Regex("""${INICIO_PALAVRA}Sta\.\s+""", RegexOption.IGNORE_CASE) to "santa ",
    Regex("""${INICIO_PALAVRA}Sto\.\s+""", RegexOption.IGNORE_CASE) to "santo ",
)

private val SUBS_ABREVIACOES_EN: List<Pair<Regex, String>> = listOf(
    Regex("""${INICIO_PALAVRA}Mr\.\s+""", RegexOption.IGNORE_CASE) to "mister ",
    Regex("""${INICIO_PALAVRA}Mrs\.\s+""", RegexOption.IGNORE_CASE) to "missus ",
    Regex("""${INICIO_PALAVRA}Ms\.\s+""", RegexOption.IGNORE_CASE) to "miss ",
    Regex("""${INICIO_PALAVRA}Dr\.\s+""", RegexOption.IGNORE_CASE) to "doctor ",
    Regex("""${INICIO_PALAVRA}Prof\.\s+""", RegexOption.IGNORE_CASE) to "professor ",
    Regex("""${INICIO_PALAVRA}vs\.\s+""", RegexOption.IGNORE_CASE) to "versus ",
    Regex("""${INICIO_PALAVRA}etc\.\s+""", RegexOption.IGNORE_CASE) to "etcetera ",
    Regex("""${INICIO_PALAVRA}St\.\s+""", RegexOption.IGNORE_CASE) to "saint ",
    Regex("""${INICIO_PALAVRA}Ave\.\s+""", RegexOption.IGNORE_CASE) to "avenue ",
    Regex("""${INICIO_PALAVRA}Dept\.\s+""", RegexOption.IGNORE_CASE) to "department ",
    Regex("""${INICIO_PALAVRA}Inc\.\s+""", RegexOption.IGNORE_CASE) to "incorporated ",
    Regex("""${INICIO_PALAVRA}Ltd\.\s+""", RegexOption.IGNORE_CASE) to "limited ",
    Regex("""${INICIO_PALAVRA}Corp\.\s+""", RegexOption.IGNORE_CASE) to "corporation ",
)

private fun sanitizarSimples(limpo: String): String {
    var t = limpo
        .replace(NBSP, ' ')
        .replace(NNBSP, ' ')
        .replace(ASPAS_DUPLAS_ABRE, '"')
        .replace(ASPAS_DUPLAS_FECHA, '"')
        .replace(ASPAS_SIMPLES_ABRE, '\'')
        .replace(ASPAS_SIMPLES_FECHA, '\'')
    t = REGEX_ESPACO_ANTES_PONTUACAO.replace(t, "$1")
    t = REGEX_PONTUACAO_FORTE_COLADA.replace(t, "$1 ")
    if (MEIA_RISCA in t || TRAVESSAO in t) {
        t = REGEX_TRAVESSAO_OU_MEIA_RISCA.replace(t, " $TRAVESSAO ")
    }
    if ('\n' in t) {
        t = REGEX_QUEBRA_HIFENIZADA.replace(t, "")
        t = REGEX_QUEBRA_ENTRE_PALAVRAS.replace(t, " ")
        t = REGEX_ESPACO_ANTES_QUEBRA.replace(t, "\n")
        t = REGEX_QUEBRAS_EXCEDENTES.replace(t, "\n\n")
    }
    if ("..." in t) {
        t = REGEX_RETICENCIAS.replace(t, ". ")
    }
    return REGEX_ESPACOS_HORIZONTAIS.replace(t, " ").trim()
}

private fun removerTravessoesSimples(texto: String): String {
    var t = texto
    t = REGEX_TRACO_INICIO.replace(t, "")
    t = REGEX_TRACO_FIM.replace(t, "")
    t = REGEX_FALA_PONTUADA.replace(t, "$1 ")
    t = REGEX_TRACO_MEIO.replace(t, ", ")
    t = REGEX_PONTUACAO_HIFEN.replace(t, "$1 ")
    t = REGEX_HIFEN_TRAVESSAO.replace(t, ", ")
    t = REGEX_VIRGULAS_DUPLAS.replace(t, ",")
    t = REGEX_VIRGULA_ANTES_FIM.replace(t, "$1")
    t = REGEX_ABERTURA_POCKET.replace(t, "").trim()
    return if (t.any { it.isLetterOrDigit() }) t else ""
}

private fun parentesesPorPausa(texto: String): String {
    if (!REGEX_TEM_PARENTESES.containsMatchIn(texto)) return texto
    var t = REGEX_ABRE_PARENTESES.replace(texto, ", ")
    t = REGEX_FECHA_PARENTESES.replace(t, ", ")
    t = REGEX_VIRGULAS_REPETIDAS.replace(t, ",")
    t = REGEX_VIRGULA_INICIO_LINHA.replace(t, "")
    t = REGEX_VIRGULA_ANTES_PONTUACAO_OU_FIM.replace(t, "")
    return t.trim()
}

private fun expandirAbreviacoesPt(texto: String): String {
    var t = REGEX_ETC_FIM_PT.replace(texto, "etcetera.")
    t = REGEX_ETC_MEIO_PT.replace(t, "etcetera")
    for ((padrao, substituto) in SUBS_ABREVIACOES_PT) {
        t = padrao.replace(t, substituto)
    }
    return t
}

private fun expandirAbreviacoesEn(texto: String): String {
    var t = texto
    for ((padrao, substituto) in SUBS_ABREVIACOES_EN) {
        t = padrao.replace(t, substituto)
    }
    return t
}
