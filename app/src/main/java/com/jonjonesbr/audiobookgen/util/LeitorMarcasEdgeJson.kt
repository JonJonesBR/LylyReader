package com.jonjonesbr.audiobookgen.util

import java.io.File

private const val RADIX_HEX = 16
private const val TAMANHO_ESCAPE_UNICODE = 4

/**
 * Parser JSON leve em Kotlin puro para o sidecar `.words.json` gerado pelo Edge TTS,
 * evitando dependência de `org.json` nos testes unitários de JVM sem Robolectric.
 */
internal object LeitorMarcasEdgeJson {

    fun carregarSidecar(audioFile: File): List<MarcaPalavraEdge> {
        val sidecar = File("${audioFile.absolutePath}.words.json")
        if (!sidecar.exists()) return emptyList()
        return runCatching { parse(sidecar.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun parse(json: String): List<MarcaPalavraEdge> {
        val objetos = extrairObjetosJson(json)
        return objetos.mapNotNull { obj ->
            val inicio = extrairCampoLong(obj, "inicio_ms")
            val fim = extrairCampoLong(obj, "fim_ms")
            val texto = extrairCampoString(obj, "texto")
            if (inicio != null && fim != null && texto != null) {
                val inicioSeguro = inicio.coerceAtLeast(0L)
                MarcaPalavraEdge(
                    inicioMs = inicioSeguro,
                    fimMs = fim.coerceAtLeast(inicioSeguro),
                    texto = texto
                )
            } else {
                null
            }
        }
    }
}

private fun extrairObjetosJson(json: String): List<String> {
    val objetos = mutableListOf<String>()
    var emString = false
    var escapado = false
    var profundidade = 0
    var inicioObj = -1
    for (i in json.indices) {
        val ch = json[i]
        when {
            escapado -> escapado = false
            emString && ch == '\\' -> escapado = true
            emString && ch == '"' -> emString = false
            emString -> Unit
            ch == '"' -> emString = true
            ch == '{' -> {
                if (profundidade == 0) inicioObj = i
                profundidade++
            }
            ch == '}' -> {
                profundidade--
                if (profundidade == 0 && inicioObj >= 0) {
                    objetos += json.substring(inicioObj, i + 1)
                    inicioObj = -1
                }
            }
        }
    }
    return objetos
}

private fun extrairCampoLong(objeto: String, chave: String): Long? =
    Regex("\"$chave\"\\s*:\\s*(-?\\d+)").find(objeto)?.groupValues?.getOrNull(1)?.toLongOrNull()

private fun extrairCampoString(objeto: String, chave: String): String? {
    val inicioChave = objeto.indexOf("\"$chave\"")
    val doisPontos = if (inicioChave >= 0) objeto.indexOf(':', inicioChave + chave.length + 2) else -1
    var i = doisPontos + 1
    while (doisPontos >= 0 && i < objeto.length && objeto[i].isWhitespace()) i++
    return if (doisPontos >= 0 && i < objeto.length && objeto[i] == '"') {
        lerStringJson(objeto, i + 1)
    } else {
        null
    }
}

private fun lerStringJson(origem: String, inicioConteudo: Int): String? {
    val sb = StringBuilder()
    var i = inicioConteudo
    while (i < origem.length) {
        val ch = origem[i]
        if (ch == '"') return sb.toString()
        if (ch == '\\' && i + 1 < origem.length) {
            i = anexarEscapeJson(origem, i, sb)
        } else {
            sb.append(ch)
            i++
        }
    }
    return null
}

private fun anexarEscapeJson(origem: String, idxBarra: Int, sb: StringBuilder): Int {
    val prox = origem[idxBarra + 1]
    if (prox == 'u' && idxBarra + 1 + TAMANHO_ESCAPE_UNICODE < origem.length) {
        val codigo = origem.substring(idxBarra + 2, idxBarra + 2 + TAMANHO_ESCAPE_UNICODE)
            .toIntOrNull(RADIX_HEX)
        if (codigo != null) {
            sb.append(codigo.toChar())
            return idxBarra + 2 + TAMANHO_ESCAPE_UNICODE
        }
    }
    val traduzido = when (prox) {
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'b' -> '\b'
        'f' -> '\u000C'
        else -> prox
    }
    sb.append(traduzido)
    return idxBarra + 2
}
