package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.MarcaPalavraEdge
import java.io.File

/**
 * Serialização do sidecar `.words.json` (no mesmo formato lido por `LeitorMarcasEdgeJson`) e
 * fatiamento seguro de textos longos acima do limite de 2.000 caracteres do `neutts_synthesize_stream_ex`.
 */
internal object NeuTtsWordMarks {
    const val LIMITE_CHARS_CHAMADA = 1_800
    private const val LIMITE_CONTROLE_JSON = 0x20
    private const val CAPACIDADE_POR_MARCA = 48
    private const val EXTRA_COLCHETES = 2

    fun sidecarDe(audioFile: File): File = File("${audioFile.absolutePath}.words.json")

    fun serializarJson(marcas: List<MarcaPalavraEdge>): String {
        val sb = StringBuilder(marcas.size * CAPACIDADE_POR_MARCA + EXTRA_COLCHETES)
        sb.append('[')
        marcas.forEachIndexed { index, marca ->
            if (index > 0) sb.append(',')
            sb.append("{\"inicio_ms\":")
            sb.append(marca.inicioMs.coerceAtLeast(0L))
            sb.append(",\"fim_ms\":")
            sb.append(marca.fimMs.coerceAtLeast(marca.inicioMs.coerceAtLeast(0L)))
            sb.append(",\"texto\":\"")
            anexarEscapadoJson(sb, marca.texto)
            sb.append("\"}")
        }
        sb.append(']')
        return sb.toString()
    }

    fun gravarSidecar(audioFile: File, marcas: List<MarcaPalavraEdge>) {
        val destino = sidecarDe(audioFile)
        if (marcas.isEmpty()) {
            destino.delete()
            return
        }
        destino.parentFile?.mkdirs()
        destino.writeText(serializarJson(marcas), Charsets.UTF_8)
    }

    /**
     * Divide [texto] em blocos de no máximo [limite] caracteres, preferindo cortes no fim de
     * frase (`.`, `!`, `?`, `\n`) e, em último caso, no último espaço antes do limite.
     */
    fun fatiarParaStream(texto: String, limite: Int = LIMITE_CHARS_CHAMADA): List<String> {
        val limpo = texto.trim()
        if (limpo.isEmpty()) return emptyList()
        val blocos = mutableListOf<String>()
        var inicio = 0
        while (inicio < limpo.length) {
            val fimMaximo = (inicio + limite).coerceAtMost(limpo.length)
            val corte = if (fimMaximo == limpo.length) fimMaximo else encontrarPontoDeCorte(limpo, inicio, fimMaximo)
            val parte = limpo.substring(inicio, corte).trim()
            if (parte.isNotEmpty()) blocos += parte
            inicio = corte
            while (inicio < limpo.length && limpo[inicio].isWhitespace()) inicio++
        }
        return blocos
    }

    private fun encontrarPontoDeCorte(texto: String, inicio: Int, fimMaximo: Int): Int {
        var corteEspaco = -1
        for (i in fimMaximo downTo inicio + 1) {
            if (ehFimDeFrase(texto, i)) return i
            if (corteEspaco < 0 && texto[i - 1].isWhitespace()) corteEspaco = i
        }
        return if (corteEspaco > inicio) corteEspaco else fimMaximo
    }

    private fun ehFimDeFrase(texto: String, pos: Int): Boolean {
        val anterior = texto[pos - 1]
        if (anterior == '\n') return true
        val fimOuEspaco = pos == texto.length || texto[pos].isWhitespace()
        return anterior in ".!?" && fimOuEspaco
    }

    private fun anexarEscapadoJson(sb: StringBuilder, valor: String) {
        for (ch in valor) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch.code < LIMITE_CONTROLE_JSON) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
    }
}
