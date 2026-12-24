package com.jonjonesbr.audiobookgen.domain

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.Reader
import java.io.Writer
import org.json.JSONArray
import org.json.JSONObject

/**
 * [TextoExtraido] em JSON: o formato que o Python devolve na extração (chaves longas) e o do cache de texto
 * do leitor (chaves curtas, para o arquivo ficar pequeno). Ler uma string só é muito mais rápido que ler o
 * dicionário Python campo a campo pela ponte Java↔Python.
 */
object TextoExtraidoJson {

    /** Resultado de `extrair_texto_estruturado_json`: {"ok", "erro"?, "capitulos", "paragrafos", "total_chars"}. */
    fun daExtracao(json: String, tituloSemNome: String): Result<TextoExtraido> {
        val raiz = JSONObject(json)
        if (!raiz.optBoolean("ok", false)) {
            return Result.failure(IllegalStateException(raiz.optString("erro", "")))
        }
        val capitulos = raiz.optJSONArray("capitulos") ?: JSONArray()
        val paragrafos = raiz.optJSONArray("paragrafos") ?: JSONArray()
        return Result.success(
            TextoExtraido(
                capitulos = List(capitulos.length()) { i ->
                    val c = capitulos.getJSONObject(i)
                    Capitulo(
                        titulo = c.optString("titulo").ifEmpty { tituloSemNome },
                        indiceParagrafoInicio = c.optInt("inicio"),
                        indiceParagrafoFim = c.optInt("fim")
                    )
                },
                paragrafos = List(paragrafos.length()) { i ->
                    val p = paragrafos.getJSONObject(i)
                    Paragrafo(p.optString("texto"), p.optInt("char_offset"), p.optInt("capitulo_idx"))
                },
                totalChars = raiz.optInt("total_chars")
            )
        )
    }

    /** Mantém o formato sem montar uma árvore JSON e uma string do livro inteiro na memória. */
    fun paraCache(saida: Writer, texto: TextoExtraido, removidas: Int = 0) {
        JsonWriter(saida).use { json ->
            json.beginObject().name("c").beginArray()
            for (c in texto.capitulos) {
                json.beginArray().value(c.titulo)
                    .value(c.indiceParagrafoInicio.toLong()).value(c.indiceParagrafoFim.toLong()).endArray()
            }
            json.endArray().name("p").beginArray()
            for (p in texto.paragrafos) {
                json.beginArray().value(p.texto)
                    .value(p.charOffset.toLong()).value(p.indiceCapitulo.toLong()).endArray()
            }
            json.endArray().name("t").value(texto.totalChars.toLong())
                .name("r").value(removidas.toLong()).endObject()
        }
    }

    /** Cada linha do cache contém uma string e dois índices, tanto para capítulos quanto para parágrafos. */
    private inline fun <T> JsonReader.lerLinhas(criar: (String, Int, Int) -> T): List<T> {
        val linhas = ArrayList<T>()
        beginArray()
        while (hasNext()) {
            beginArray()
            linhas.add(criar(nextString(), nextInt(), nextInt()))
            endArray()
        }
        endArray()
        return linhas
    }

    /** O cache antigo sem "r" continua válido. Um cache truncado deve falhar para ser descartado. */
    fun doCacheComRemovidas(entrada: Reader): Pair<TextoExtraido, Int> = JsonReader(entrada).use { json ->
        var capitulos: List<Capitulo>? = null
        var paragrafos: List<Paragrafo>? = null
        var total: Int? = null
        var removidas = 0
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "c" -> capitulos = json.lerLinhas(::Capitulo)
                "p" -> paragrafos = json.lerLinhas(::Paragrafo)
                "t" -> total = json.nextInt()
                "r" -> removidas = json.nextInt()
                else -> json.skipValue()
            }
        }
        json.endObject()
        require(json.peek() == JsonToken.END_DOCUMENT)
        TextoExtraido(requireNotNull(capitulos), requireNotNull(paragrafos), requireNotNull(total)) to removidas
    }
}
