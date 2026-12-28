package com.jonjonesbr.audiobookgen.domain

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Busca no Wikisource. A lista de versões tem uma introdução, mas não contém o livro. */
object CatalogoWikisource {
    const val POR_PAGINA = 20
    private const val EXPORT_BASE = "https://ws-export.wmcloud.org/"
    private const val CATEGORIA_VERSOES = "Categoria:!Listas de versões"

    /** O Wikisource é um site por idioma: "todos" não existe, então cai no português. */
    fun idiomaEfetivo(idioma: IdiomaBusca): String = idioma.codigo ?: IdiomaBusca.PT.codigo!!

    fun urlBusca(consulta: String, idioma: IdiomaBusca, deslocamento: Int = 0): String {
        val lang = idiomaEfetivo(idioma)
        val q = URLEncoder.encode(consulta.trim(), "UTF-8")
        // O gerador devolve as categorias junto com os resultados, sem uma consulta extra por livro.
        val categorias = if (lang == "pt") {
            "&prop=categories&clcategories=" + URLEncoder.encode(CATEGORIA_VERSOES, "UTF-8") + "&cllimit=$POR_PAGINA"
        } else ""
        return "https://$lang.wikisource.org/w/api.php?action=query&generator=search&gsrsearch=$q" +
            "&gsrnamespace=0&gsrlimit=$POR_PAGINA&gsroffset=$deslocamento&format=json&formatversion=2$categorias"
    }

    fun urlEpub(titulo: String, idioma: IdiomaBusca): String =
        "${EXPORT_BASE}?format=epub&lang=${idiomaEfetivo(idioma)}&page=" +
            URLEncoder.encode(titulo.replace(' ', '_'), "UTF-8")

    /** Subpáginas ("Dom Casmurro/I") são capítulos. Uma edição indicada pelo índice pode ter barra. */
    fun interpretar(json: String, idioma: IdiomaBusca): ResultadoBusca {
        val raiz = JSONObject(json)
        val paginas = raiz.optJSONObject("query")?.optJSONArray("pages") ?: JSONArray()
        val livros = (0 until paginas.length()).map { paginas.getJSONObject(it) }
            .sortedBy { it.optInt("index") }
            .mapNotNull { pagina ->
                val titulo = pagina.optString("title").trim()
                val categoria = pagina.optJSONArray("categories")?.optJSONObject(0)?.optString("title")
                if (titulo.isEmpty() || '/' in titulo) null
                else obra(titulo, idioma, categoria == CATEGORIA_VERSOES)
            }
        val proximo = raiz.optJSONObject("continue")?.optInt("gsroffset", -1)?.takeIf { it > 0 }
        return ResultadoBusca(livros, proximo)
    }

    internal fun obra(titulo: String, idioma: IdiomaBusca, indice: Boolean = false): LivroEncontrado {
        val lang = idiomaEfetivo(idioma)
        val id = Integer.toHexString(titulo.hashCode())
        return LivroEncontrado(
            // Um antigo EPUB só com a introdução não pode esconder a escolha da edição.
            chave = if (indice) "wikisource-$lang-indice-$id" else "wikisource-$lang-$id",
            titulo = titulo,
            autor = "",
            idioma = lang.uppercase(),
            urlEpub = if (indice) "" else urlEpub(titulo, idioma),
            indiceWikisource = indice
        )
    }
}
