package com.jonjonesbr.audiobookgen.domain

/** Confiança da atribuição offline de uma fala (orienta revisão e modo híbrido de IA). */
enum class SpeechConfidence { HIGH, AMBIGUOUS }

private const val MAX_LEN_CABECALHO_CENA = 60
private const val MIN_LEN_SOBRENOME_FUSAO = 3
private const val MIN_LEN_FALA_VOCATIVO = 3
private const val MIN_LEN_NOME_VOCATIVO = 2

private val SCENE_BREAK_SYMBOL = Regex("^[\\s*\\-—–=~•#·.]{3,}$")
private val CHAPTER_HEADING = Regex(
    "^(?:cap[ií]tulo|chapter|parte|part|pr[oó]logo|ep[ií]logo|prologue|epilogue)\\b.{0,50}$",
    RegexOption.IGNORE_CASE
)
private val ROMAN_HEADING = Regex("^[IVXLCDM]{1,7}\\.?$")
private val VOCATIVE_PREFIX = "(?:(?:ei|oi|ol[áa]|escuta|escute|olha|olhe|diga|me\\s+diga|" +
    "venha|vem|escucha|oye|mira|hey|listen|look),?\\s+)?"
private val MALE_TITLES = setOf(
    "sr", "senhor", "seu", "dom", "dr", "doutor", "prof", "professor",
    "rei", "tio", "padre", "frei", "mr", "sir", "lord", "don"
)
private val FEMALE_TITLES = setOf(
    "sra", "senhora", "srta", "senhorita", "dona", "dra", "doutora", "profa",
    "professora", "rainha", "tia", "mrs", "ms", "miss", "lady"
)

/** Verdadeiro em linhas de quebra de cena (`* * *`, `---`) ou cabeçalhos curtos de capítulo. */
internal fun ehQuebraDeCena(texto: String): Boolean {
    val limpo = texto.trim()
    return limpo.isEmpty() ||
        (SCENE_BREAK_SYMBOL.matches(limpo) && limpo.none { it.isLetterOrDigit() }) ||
        (limpo.length <= MAX_LEN_CABECALHO_CENA && (CHAPTER_HEADING.matches(limpo) || ROMAN_HEADING.matches(limpo)))
}

/**
 * Verdadeiro quando o parágrafo abre aspas de diálogo sem fechá-las no mesmo parágrafo
 * (convenção literária de fala longa que continua no parágrafo seguinte).
 */
internal fun detectarFalaAspasSemFechamento(texto: String): Boolean {
    val limpo = texto.trim()
    return when {
        limpo.startsWith('“') -> !limpo.contains('”')
        limpo.startsWith('«') -> !limpo.contains('»')
        limpo.startsWith('"') -> limpo.count { it == '"' } == 1
        else -> false
    }
}

/** Verdadeiro quando o parágrafo começa abrindo aspas (para continuação de fala em múltiplos parágrafos). */
internal fun comecaComAspasAbertas(texto: String): Boolean {
    val limpo = texto.trimStart()
    return limpo.startsWith('“') || limpo.startsWith('«') || limpo.startsWith('"')
}

/**
 * Auto-fusão conservadora de variantes do mesmo personagem:
 * ex.: "Fitzwilliam Darcy" + "Sr. Darcy"/"Darcy" fundem quando apenas um personagem multi-palavra
 * possui o sobrenome "Darcy" e não há conflito de título de gênero (ex.: Sr. vs Sra.).
 */
internal fun resolverAliasesAutomaticos(
    nomesPorId: Map<String, Set<String>>,
    contagens: Map<String, Int>,
    normalizar: (String) -> String,
    titulos: Set<String>
): Map<String, String> {
    val generosPorTitulo = nomesPorId.mapValues { (_, nomes) -> generoPorTitulo(nomes, normalizar) }
    val donosDeSobrenome = coletarDonosDeSobrenome(nomesPorId, normalizar, titulos)
    val aliases = mutableMapOf<String, String>()
    donosDeSobrenome.forEach { (sobrenome, donos) ->
        val idCompleto = donos.singleOrNull()
        val idSobrenome = "character:$sobrenome"
        val podeFundir = idCompleto != null &&
            idSobrenome != idCompleto &&
            idSobrenome in nomesPorId &&
            !conflitoDeGenero(generosPorTitulo[idCompleto], generosPorTitulo[idSobrenome])
        if (podeFundir && idCompleto != null) {
            val qtdCompleto = contagens[idCompleto] ?: 0
            val qtdSobrenome = contagens[idSobrenome] ?: 0
            if (qtdSobrenome >= qtdCompleto) {
                aliases[idCompleto] = idSobrenome
            } else {
                aliases[idSobrenome] = idCompleto
            }
        }
    }
    return aliases
}

private fun coletarDonosDeSobrenome(
    nomesPorId: Map<String, Set<String>>,
    normalizar: (String) -> String,
    titulos: Set<String>
): Map<String, Set<String>> {
    val donos = mutableMapOf<String, MutableSet<String>>()
    nomesPorId.forEach { (id, nomes) ->
        nomes.map { tokensNucleo(it, normalizar, titulos) }
            .filter { it.size >= 2 }
            .forEach { tokens ->
                val sobrenome = tokens.last()
                if (sobrenome.length >= MIN_LEN_SOBRENOME_FUSAO) {
                    donos.getOrPut(sobrenome) { mutableSetOf() }.add(id)
                }
            }
    }
    return donos
}

private fun tokensNucleo(nome: String, normalizar: (String) -> String, titulos: Set<String>): List<String> =
    nome.trim()
        .split(Regex("\\s+"))
        .map { normalizar(it).trimEnd('.') }
        .filter { it.isNotBlank() }
        .dropWhile { it in titulos }

private fun generoPorTitulo(nomes: Set<String>, normalizar: (String) -> String): SpeakerGender {
    var masc = false
    var fem = false
    nomes.forEach { nome ->
        val tokens = nome.trim().split(Regex("\\s+")).map { normalizar(it).trimEnd('.') }
        if (tokens.any { it in MALE_TITLES }) masc = true
        if (tokens.any { it in FEMALE_TITLES }) fem = true
    }
    return when {
        masc && !fem -> SpeakerGender.MALE
        fem && !masc -> SpeakerGender.FEMALE
        else -> SpeakerGender.UNKNOWN
    }
}

private fun conflitoDeGenero(a: SpeakerGender?, b: SpeakerGender?): Boolean =
    (a == SpeakerGender.MALE && b == SpeakerGender.FEMALE) ||
        (a == SpeakerGender.FEMALE && b == SpeakerGender.MALE)

/**
 * Detecta vocativo na fala ("— Maria, venha cá!", "— O que acha, Pedro?") para prever quem responde
 * na próxima fala sem atribuição. Só devolve se exatamente UM personagem conhecido diferente de
 * [falanteAtual] for interpelado.
 */
internal fun detectarVocativo(
    fala: String,
    falanteAtual: String,
    elencoPermitido: Set<String>,
    nomesDeExibicao: Map<String, String>,
    removerTitulo: (String) -> String
): String? {
    val limpo = fala.trim()
    if (limpo.length < MIN_LEN_FALA_VOCATIVO) return null
    val encontrados = linkedSetOf<String>()
    for (id in elencoPermitido) {
        if (id == falanteAtual) continue
        val nomeOriginal = nomesDeExibicao[id] ?: continue
        val variantes = listOf(nomeOriginal, removerTitulo(nomeOriginal).trim())
            .filter { it.length >= MIN_LEN_NOME_VOCATIVO }
            .distinct()
        if (variantes.any { casaVocativo(limpo, it) }) {
            encontrados += id
        }
    }
    return encontrados.singleOrNull()
}

private fun casaVocativo(fala: String, nome: String): Boolean {
    val escapado = Regex.escape(nome)
    val inicio = Regex("^[\"“«—–\\-\\s]*$VOCATIVE_PREFIX$escapado\\s*[,!?]", RegexOption.IGNORE_CASE)
    val fim = Regex(",\\s*$escapado\\s*[.!?…\"”»]*$", RegexOption.IGNORE_CASE)
    val meio = Regex(",\\s*$escapado\\s*,", RegexOption.IGNORE_CASE)
    return inicio.containsMatchIn(fala) || fim.containsMatchIn(fala) || meio.containsMatchIn(fala)
}
