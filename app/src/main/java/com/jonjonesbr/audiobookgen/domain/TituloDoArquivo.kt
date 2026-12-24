package com.jonjonesbr.audiobookgen.domain

/** Extensões que, quando aparecem no fim do título, são o nome do arquivo e não um título. */
private val EXTENSAO_NO_FIM = Regex("\\.(pdf|docx?|mobi|azw3?|epub|txt|rtf|odt|html?|md)$", RegexOption.IGNORE_CASE)
private val SO_DIGITOS = Regex("\\d+")
private val SEM_TITULO = setOf("untitled", "sem título", "sem titulo")

/**
 * Título que o próprio arquivo declara (PDF, MOBI, DOCX), ou null quando é vazio ou lixo de ferramenta.
 * Esses valores são comuns em metadado gerado automaticamente e não servem como título do livro.
 */
fun tituloUtil(titulo: String?): String? {
    val limpo = titulo?.trim().orEmpty()
    val lixo = limpo.isEmpty() ||
        limpo.lowercase() in SEM_TITULO ||
        limpo.startsWith("Microsoft Word - ", ignoreCase = true) ||
        EXTENSAO_NO_FIM.containsMatchIn(limpo) ||
        SO_DIGITOS.matches(limpo)
    return if (lixo) null else limpo
}

/**
 * Título de um PDF, MOBI ou DOCX importado: o escolhido pela pessoa ou vindo do catálogo vence o do arquivo,
 * e o nome do arquivo só entra quando nenhum dos dois serve.
 */
fun escolherTituloDoArquivo(tituloDoArquivo: String?, tituloPreferido: String?, nomeExibicao: String): String =
    tituloPreferido?.trim()?.ifBlank { null } ?: tituloUtil(tituloDoArquivo) ?: nomeExibicao
