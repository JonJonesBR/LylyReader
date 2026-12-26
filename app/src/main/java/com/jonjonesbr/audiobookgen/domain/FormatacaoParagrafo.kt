package com.jonjonesbr.audiobookgen.domain

/** Papel estrutural de um parágrafo no livro (retrocompatível: ausente = [CORPO]). */
enum class TipoParagrafo(val codigo: String) {
    CORPO("p"),
    TITULO("h1"),
    SUBTITULO("h2"),
    CITACAO("q"),
    SEPARADOR("hr"),
    LISTA("li");

    companion object {
        fun porCodigo(codigo: String?): TipoParagrafo =
            entries.firstOrNull { it.codigo == codigo } ?: CORPO
    }
}

/** Estilo inline leve dentro de um parágrafo. */
enum class TipoEstiloInline(val codigo: String) {
    ITALICO("i"),
    NEGRITO("b"),
    NOTA("n");

    companion object {
        fun porCodigo(codigo: String?): TipoEstiloInline? =
            entries.firstOrNull { it.codigo == codigo }
    }
}

/** Intervalo [inicio, fim) dentro de [Paragrafo.texto] com um estilo inline. */
data class EstiloInline(
    val inicio: Int,
    val fim: Int,
    val tipo: TipoEstiloInline
)

private const val MAX_LEN_TITULO_INFERIDO = 90
private const val MAX_LEN_ITEM_LISTA = 220

private val RE_SEPARADOR_CENA = Regex("^[\\s*\\-—–=~•#·.]{3,}$")
private val RE_TITULO_CAPITULO = Regex(
    "^(?:cap[ií]tulo|chapter|parte|part|pr[oó]logo|ep[ií]logo|prologue|epilogue|livro|book)\\b.{0,60}$",
    RegexOption.IGNORE_CASE
)
private val RE_ROMANO_SOLTO = Regex("^[IVXLCDM]{1,7}\\.?$")
private val RE_ITEM_LISTA = Regex("^(?:[•▪◦*]\\s+|\\d{1,3}[.)]\\s+).+")
private val RE_NOTA_COLCHETES = Regex("\\[\\d{1,3}\\]")
private val RE_NOTA_SOBRESCRITO = Regex("[¹²³⁴⁵⁶⁷⁸⁹⁰]+")
private val UNIDADES_MEDIDA = setOf("m", "km", "cm", "mm", "dm", "hm", "dam")

/**
 * Infere o [TipoParagrafo] a partir do texto quando a extração não trouxe tipo explícito
 * (ex.: livros em cache antigo ou texto puro). Conservadora para não marcar prosa normal.
 */
fun inferirTipoParagrafo(
    texto: String,
    indiceNoCapitulo: Int = -1,
    tituloCapitulo: String? = null
): TipoParagrafo {
    val limpo = texto.trim()
    return when {
        limpo.isEmpty() -> TipoParagrafo.CORPO
        RE_SEPARADOR_CENA.matches(limpo) && limpo.none { it.isLetterOrDigit() } -> TipoParagrafo.SEPARADOR
        ehTituloInferido(limpo, indiceNoCapitulo, tituloCapitulo) -> TipoParagrafo.TITULO
        limpo.length <= MAX_LEN_ITEM_LISTA && RE_ITEM_LISTA.matches(limpo) -> TipoParagrafo.LISTA
        else -> TipoParagrafo.CORPO
    }
}

private fun ehTituloInferido(limpo: String, indiceNoCapitulo: Int, tituloCapitulo: String?): Boolean {
    if (limpo.length > MAX_LEN_TITULO_INFERIDO) return false
    val bateTituloCapitulo = indiceNoCapitulo == 0 &&
        !tituloCapitulo.isNullOrBlank() &&
        limpo.equals(tituloCapitulo.trim(), ignoreCase = true)
    val batePadraoCapitulo = RE_TITULO_CAPITULO.matches(limpo) ||
        (indiceNoCapitulo == 0 && RE_ROMANO_SOLTO.matches(limpo))
    return bateTituloCapitulo || batePadraoCapitulo
}

private fun precedidoPorUnidade(texto: String, inicio: Int): Boolean {
    var pos = inicio
    while (pos > 0 && texto[pos - 1].isLetter()) pos--
    return pos < inicio && texto.substring(pos, inicio).lowercase() in UNIDADES_MEDIDA
}

/** Localiza marcadores numéricos de nota de rodapé (`[1]`, `¹`, `²³`) no texto exibido. */
fun detectarSpansDeNota(texto: String): List<EstiloInline> {
    if (texto.isEmpty()) return emptyList()
    val encontrados = mutableListOf<EstiloInline>()
    RE_NOTA_COLCHETES.findAll(texto).forEach { m ->
        encontrados += EstiloInline(m.range.first, m.range.last + 1, TipoEstiloInline.NOTA)
    }
    RE_NOTA_SOBRESCRITO.findAll(texto).forEach { m ->
        if (!precedidoPorUnidade(texto, m.range.first)) {
            encontrados += EstiloInline(m.range.first, m.range.last + 1, TipoEstiloInline.NOTA)
        }
    }
    return encontrados.sortedBy { it.inicio }
}

/**
 * Remove marcadores numéricos de nota de rodapé (`[1]`, `¹`) apenas para a síntese de voz,
 * preservando unidades de medida como `m²`, `km²`, `cm³`.
 */
fun removerMarcadoresDeNotaParaFala(texto: String): String {
    if (texto.isEmpty()) return texto
    val semColchetes = RE_NOTA_COLCHETES.replace(texto, "")
    val semSobrescrito = RE_NOTA_SOBRESCRITO.replace(semColchetes) { m ->
        if (precedidoPorUnidade(semColchetes, m.range.first)) m.value else ""
    }
    return semSobrescrito
        .replace(Regex(" {2,}"), " ")
        .replace(Regex(" ([.,;:!?])"), "$1")
        .trim()
}
