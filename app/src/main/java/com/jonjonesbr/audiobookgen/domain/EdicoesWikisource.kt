package com.jonjonesbr.audiobookgen.domain

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Os índices em português ligam a transcrições e a originais digitalizados no Wikimedia Commons. */
object EdicoesWikisource {
    private const val API = "https://pt.wikisource.org/w/api.php?format=json&formatversion=2"
    private const val GALERIA = 104
    private const val POR_CONSULTA = 10

    fun consultar(indice: LivroEncontrado, obter: (String) -> String): List<LivroEncontrado> {
        require(indice.indiceWikisource && indice.idioma == "PT")
        val pagina = URLEncoder.encode(indice.titulo, "UTF-8")
        val json = obter("$API&action=parse&prop=links&page=$pagina")
        val links = JSONObject(json).getJSONObject("parse").getJSONArray("links")
        val obras = mutableListOf<LivroEncontrado>()
        val arquivos = mutableListOf<String>()
        for (i in 0 until links.length()) {
            val link = links.getJSONObject(i)
            val titulo = link.optString("title").trim()
            if (!link.optBoolean("exists") || titulo.isBlank() || titulo == indice.titulo) continue
            when (link.optInt("ns", -1)) {
                0 -> obras += CatalogoWikisource.obra(titulo, IdiomaBusca.PT)
                GALERIA -> if (titulo.endsWith(".pdf", ignoreCase = true)) arquivos += titulo.substringAfter(':')
            }
        }
        return (obras + digitalizacoes(arquivos.distinct(), obter)).distinctBy { it.chave }
    }

    private fun digitalizacoes(nomes: List<String>, obter: (String) -> String): List<LivroEncontrado> =
        nomes.chunked(POR_CONSULTA).flatMap { lote ->
            val titulos = URLEncoder.encode(lote.joinToString("|") { "File:$it" }, "UTF-8")
            val json = obter("$API&action=query&prop=imageinfo&iiprop=url%7Csize&titles=$titulos")
            val paginas = JSONObject(json).optJSONObject("query")?.optJSONArray("pages") ?: JSONArray()
            val porNome = (0 until paginas.length()).map { paginas.getJSONObject(it) }
                .associateBy { it.optString("title").substringAfter(':') }
            lote.mapNotNull { nome ->
                porNome[nome]?.optJSONArray("imageinfo")?.optJSONObject(0)?.let { pdf(nome, it) }
            }
        }

    private fun pdf(nome: String, info: JSONObject): LivroEncontrado? {
        val url = info.optString("url").substringBefore('?')
        val bytes = info.optLong("size")
        if (!url.startsWith("https://upload.wikimedia.org/") || bytes !in 1..LinkDeLivro.MAX_BYTES) return null
        return LivroEncontrado(
            chave = "wikisource-pt-pdf-${Integer.toHexString(nome.hashCode())}",
            titulo = nome.dropLast(".pdf".length),
            autor = "",
            idioma = "PT",
            urlEpub = url,
            bytesPdf = bytes
        )
    }
}
