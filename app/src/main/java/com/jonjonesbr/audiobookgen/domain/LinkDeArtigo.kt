package com.jonjonesbr.audiobookgen.domain

import java.net.HttpURLConnection
import java.net.URI

/**
 * Artigo da web importado por link: regras puras (testadas). O texto é tirado da página por `artigo_web.py`; o fluxo
 * está em [com.jonjonesbr.audiobookgen.data.ImportacaoDeLink].
 */
object LinkDeArtigo {
    /** Bem menor que o de um arquivo: a página é analisada inteira na memória (mesmo valor em `artigo_web.py`). */
    const val MAX_BYTES = 8L * 1024L * 1024L

    private const val NOME_PADRAO = "artigo"

    /** Nestes sites a página é a tela de download ou de login, nunca um artigo. */
    private val SITES_DE_ARQUIVOS = setOf(
        "drive.google.com", "docs.google.com", "drive.usercontent.google.com", "accounts.google.com", "dropbox.com",
        "onedrive.live.com", "1drv.ms"
    )
    private const val HTTP_BLOQUEIO_LEGAL = 451
    private val RESPOSTAS_DE_RECUSA =
        setOf(HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN, HTTP_BLOQUEIO_LEGAL)
    private val regexCharset = Regex("charset\\s*=\\s*[\"']?([\\w.:-]+)", RegexOption.IGNORE_CASE)

    /** Falso em site de arquivos e quando o endereço prometia um livro (`.../livro.epub`) e abriu uma página. */
    fun podeSerArtigo(urlFinal: String): Boolean {
        val formato = formatoDe(LinkDeLivro.nomeDoArquivo(urlFinal, null).orEmpty(), null)
        return siteDe(urlFinal) !in SITES_DE_ARQUIVOS && (formato == null || formato == FormatoDeLivro.HTML)
    }

    /** O charset informado pelo servidor no `Content-Type`, se houver. */
    fun charsetDe(contentType: String?): String? =
        contentType?.let { regexCharset.find(it) }?.groupValues?.get(1)

    /** Site que recusa o app (pede login, bloqueia robôs) não é falha de conexão: tentar de novo não resolve. */
    fun motivoDaResposta(codigo: Int): MotivoLink =
        if (codigo in RESPOSTAS_DE_RECUSA) MotivoLink.RECUSADO else MotivoLink.REDE

    /** Nome do arquivo: o título da página ou, sem ele, o endereço do site. */
    fun nomeDoArquivo(titulo: String, urlFinal: String): String =
        nomeLimpo(titulo).ifEmpty { nomeLimpo(siteDe(urlFinal)) }.ifEmpty { NOME_PADRAO } + ".html"

    private fun siteDe(url: String): String =
        runCatching { URI(url).host }.getOrNull().orEmpty().lowercase().removePrefix("www.")
}
