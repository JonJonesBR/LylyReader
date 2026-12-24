package com.jonjonesbr.audiobookgen.domain

/** O que veio num texto enviado por outro app pelo menu Compartilhar. */
sealed interface TextoCompartilhado {
    /** Só um endereço, ou um título curto seguido dele: segue para o fluxo de importar por link, já preenchido. */
    data class Link(val url: String) : TextoCompartilhado

    /** Demais textos: viram um `.txt` na biblioteca. [nomeArquivo] já traz a extensão. */
    data class Livro(val nomeArquivo: String, val texto: String) : TextoCompartilhado

    data object Vazio : TextoCompartilhado
}

private const val TAMANHO_MAXIMO_NOME = 60
private const val PALAVRAS_DO_NOME = 6

/** Navegadores e apps de notícias mandam o título e, no fim, o endereço. Texto maior já é o próprio conteúdo. */
private const val TAMANHO_MAXIMO_ANTES_DO_LINK = 200
private const val EXTENSAO_TXT = ".txt"

/** Nome usado quando o assunto e o texto não deixam nada depois de tirar os caracteres proibidos. */
private const val NOME_PADRAO = "TXT"

// Só endereço com esquema ou www: uma palavra solta com ponto (ex.: "Dom.Casmurro") continua sendo texto.
private val regexLink = Regex("(https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
private val regexEspacos = Regex("\\s+")

// Caracteres que não podem aparecer num nome de arquivo (e controles).
private val regexProibidos = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

/**
 * Decide o que fazer com o texto de um Compartilhar. Regra pura: não lê arquivo nem rede.
 * Anexo tem prioridade e não passa por aqui (quem chama confere antes).
 */
fun interpretarCompartilhado(assunto: String?, texto: String?): TextoCompartilhado {
    val limpo = texto?.trim().orEmpty()
    val link = linkNoFim(limpo)
    return when {
        limpo.isEmpty() -> TextoCompartilhado.Vazio
        link != null -> TextoCompartilhado.Link(link)
        else -> TextoCompartilhado.Livro(nomeDoTextoCompartilhado(assunto, limpo) + EXTENSAO_TXT, texto.orEmpty())
    }
}

/** O endereço que encerra o texto, quando antes dele não há nada ou só um título curto, sem outro endereço. */
private fun linkNoFim(texto: String): String? {
    val fim = texto.takeLastWhile { !it.isWhitespace() }
    val antes = texto.dropLast(fim.length)
    val soTitulo = antes.length <= TAMANHO_MAXIMO_ANTES_DO_LINK && !antes.contains("://")
    return fim.takeIf { soTitulo && regexLink.matches(it) }
}

/** Nome do livro: o assunto, ou as primeiras palavras do texto; até 60 caracteres, sem caracteres proibidos. */
internal fun nomeDoTextoCompartilhado(assunto: String?, texto: String): String {
    val inicioDoTexto = texto.split(regexEspacos).take(PALAVRAS_DO_NOME).joinToString(" ")
    return nomeLimpo(assunto.orEmpty()).ifEmpty { nomeLimpo(inicioDoTexto) }.ifEmpty { NOME_PADRAO }
}

internal fun nomeLimpo(nome: String): String =
    nome.replace(regexProibidos, " ").replace(regexEspacos, " ").trim().take(TAMANHO_MAXIMO_NOME).trim()
