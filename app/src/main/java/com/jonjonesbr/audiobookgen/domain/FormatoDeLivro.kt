package com.jonjonesbr.audiobookgen.domain

/**
 * Os formatos de livro que o app abre: a única lista de extensões e tipos MIME do lado Kotlin. O manifesto e
 * `FORMATOS_SUPORTADOS` (core_processor_android.py) acompanham esta lista, e há teste para os dois.
 * A primeira extensão é a que se dá a um arquivo que chega sem nome de extensão.
 */
enum class FormatoDeLivro(val extensoes: Set<String>, val mimes: Set<String>) {
    EPUB(setOf("epub"), setOf("application/epub+zip")),
    PDF(setOf("pdf"), setOf("application/pdf")),
    TXT(setOf("txt"), setOf("text/plain")),
    MD(setOf("md"), setOf("text/markdown")),
    DOC(setOf("doc"), setOf("application/msword")),
    DOCX(setOf("docx"), setOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
    MOBI(setOf("mobi"), setOf("application/x-mobipocket-ebook")),
    AZW3(setOf("azw3"), setOf("application/vnd.amazon.mobi8-ebook", "application/x-mobi8-ebook")),
    FB2(setOf("fb2"), setOf("application/x-fictionbook+xml", "application/x-fictionbook", "text/fb2+xml")),
    HTML(setOf("html", "htm", "xhtml"), setOf("text/html", "application/xhtml+xml"))
}

/** Formato pela extensão do [nome]; sem extensão conhecida, pelo [mime]. Nulo se o app não abre. */
fun formatoDe(nome: String, mime: String?): FormatoDeLivro? {
    val extensao = nome.substringAfterLast('.', "").lowercase()
    val tipo = mime?.substringBefore(';')?.trim()?.lowercase()
    return FormatoDeLivro.values().firstOrNull { extensao in it.extensoes }
        ?: FormatoDeLivro.values().firstOrNull { tipo in it.mimes }
}
