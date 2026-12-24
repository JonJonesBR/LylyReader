package com.jonjonesbr.audiobookgen.domain

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.Reader
import java.io.Writer

/**
 * [TextoExtraido] em JSON compacto, compartilhado entre a extração do Python e o cache de texto
 * do leitor (chaves curtas, para o arquivo ficar pequeno). Ler uma string só é muito mais rápido que ler o
 * dicionário Python campo a campo pela ponte Java↔Python.
 */
object TextoExtraidoJson {

    /** O Python entrega as mesmas linhas compactas do cache, ou um objeto com a mensagem de erro. */
    fun daExtracao(json: String, tituloSemNome: String): Result<TextoExtraido> = runCatching {
        ler(json.reader(), null, tituloSemNome).first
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
    fun doCacheComRemovidas(entrada: Reader, bruto: TextoExtraido? = null): Pair<TextoExtraido, Int> =
        ler(entrada, bruto, "")

    private fun ler(entrada: Reader, bruto: TextoExtraido?, semNome: String) = JsonReader(entrada).use { json ->
        var capitulos: List<Capitulo>? = null
        var paragrafos: List<Paragrafo>? = null
        var total: Int? = null
        var removidas = 0
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "erro" -> error(json.nextString())
                "c" -> capitulos = json.lerLinhas { nome, inicio, fim ->
                    Capitulo(nome.ifEmpty { semNome }, inicio, fim)
                }
                "d" -> {
                    val limpo = json.aplicarLimpeza(requireNotNull(bruto))
                    capitulos = limpo.capitulos
                    paragrafos = limpo.paragrafos
                    total = limpo.totalChars
                }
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

    private fun JsonReader.aplicarLimpeza(bruto: TextoExtraido): TextoExtraido {
        val paragrafos = ArrayList<Paragrafo>(bruto.paragrafos.size)
        var offset = 0
        beginArray()
        for (original in bruto.paragrafos) {
            val texto = if (peek() == JsonToken.NULL) {
                nextNull()
                original.texto
            } else {
                nextString()
            }.trim()
            if (texto.isBlank()) continue
            val igual = texto == original.texto
            val trecho = if (igual && original.charOffset == offset) original else {
                original.copy(texto = if (igual) original.texto else texto, charOffset = offset)
            }
            paragrafos.add(trecho)
            offset += texto.length + 2
        }
        endArray()
        return TextoExtraido(reconstruirCapitulos(bruto.capitulos, paragrafos), paragrafos, offset)
    }
}
