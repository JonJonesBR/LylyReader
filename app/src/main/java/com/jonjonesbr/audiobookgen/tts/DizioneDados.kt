// Porte fiel do dizione-ptbr (tabelas de regras do Python): estruturar diferente arriscaria divergir do original.
// A fidelidade é garantida pelo DizionePtbrTest contra as saídas de referência.
@file:Suppress("CyclomaticComplexMethod", "MagicNumber", "ThrowsCount", "UseRequire")

package com.jonjonesbr.audiobookgen.tts

import java.io.InputStream

/**
 * Carrega o léxico (`lexicon.tsv`, uma palavra por linha: `palavra<TAB>fones`) e a tabela de abertura
 * (`open_table.json`) a partir de um fluxo, sem Android: o app passa os assets, o teste passa arquivos.
 */
internal object DizioneDados {

    fun lexico(fluxo: InputStream): Map<String, List<Fone>> {
        val lex = HashMap<String, List<Fone>>()
        fluxo.bufferedReader(Charsets.UTF_8).use { leitor ->
            leitor.forEachLine { linha ->
                val tab = linha.indexOf('\t')
                val palavra = if (tab < 0) linha else linha.substring(0, tab)
                val fones = if (tab < 0) "" else linha.substring(tab + 1)
                lex[palavra] = PyTexto.dividirEspacos(fones).map { t ->
                    Fone(t.trimStart(ACENTO_TONICO), if (t.startsWith(ACENTO_TONICO)) 1 else 0)
                }
            }
        }
        return lex
    }

    fun tabelaAbertura(fluxo: InputStream): Map<String, String> {
        val texto = fluxo.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val lido = JsonMinimo.ler(texto) as Map<*, *>
        return lido.entries.associate { e -> (e.key as String) to (e.value as String) }
    }

    /** ˈ, o marcador de tônica do dicionário. */
    private const val ACENTO_TONICO = 'ˈ'
}

/**
 * Leitor JSON mínimo (objetos, listas, textos, inteiros, true/false/null), sem biblioteca. Devolve
 * `Map<String, Any?>`, `List<Any?>`, `String`, `Int`, `Boolean` ou `null`. Não aceita decimais nem notação
 * científica: os arquivos do dizione-ptbr só trazem inteiros.
 */
internal object JsonMinimo {

    fun ler(texto: String): Any? {
        val leitor = Leitor(texto)
        val valor = leitor.valor()
        leitor.fimDoTexto()
        return valor
    }

    private class Leitor(private val s: String) {
        private var i = 0

        fun valor(): Any? {
            espacos()
            val c = s.getOrNull(i) ?: throw IllegalArgumentException("JSON incompleto")
            return when {
                c == '{' -> objeto()
                c == '[' -> lista()
                c == '"' -> texto()
                c == 't' -> literal("true", true)
                c == 'f' -> literal("false", false)
                c == 'n' -> literal("null", null)
                c == '-' || c.isDigit() -> numero()
                else -> throw IllegalArgumentException("JSON inesperado na posição $i")
            }
        }

        fun fimDoTexto() {
            espacos()
            if (i != s.length) throw IllegalArgumentException("JSON com texto sobrando na posição $i")
        }

        private fun espacos() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun esperar(c: Char) {
            espacos()
            if (s.getOrNull(i) != c) throw IllegalArgumentException("JSON: esperado '$c' na posição $i")
            i++
        }

        private fun objeto(): Map<String, Any?> {
            esperar('{')
            val mapa = LinkedHashMap<String, Any?>()
            espacos()
            if (s.getOrNull(i) == '}') {
                i++
                return mapa
            }
            while (true) {
                espacos()
                val chave = texto()
                esperar(':')
                mapa[chave] = valor()
                espacos()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return mapa
                    }
                    else -> throw IllegalArgumentException("JSON: esperado ',' ou '}' na posição $i")
                }
            }
        }

        private fun lista(): List<Any?> {
            esperar('[')
            val out = ArrayList<Any?>()
            espacos()
            if (s.getOrNull(i) == ']') {
                i++
                return out
            }
            while (true) {
                out.add(valor())
                espacos()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return out
                    }
                    else -> throw IllegalArgumentException("JSON: esperado ',' ou ']' na posição $i")
                }
            }
        }

        private fun texto(): String {
            espacos()
            if (s.getOrNull(i) != '"') throw IllegalArgumentException("JSON: texto esperado na posição $i")
            i++
            val sb = StringBuilder()
            while (true) {
                val c = s.getOrNull(i) ?: throw IllegalArgumentException("JSON: texto sem fim")
                i++
                if (c == '"') return sb.toString()
                if (c != '\\') {
                    sb.append(c)
                    continue
                }
                val e = s.getOrNull(i) ?: throw IllegalArgumentException("JSON: escape sem fim")
                i++
                when (e) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        sb.append(s.substring(i, i + 4).toInt(16).toChar())
                        i += 4
                    }
                    else -> sb.append(e)                            // \" \\ \/
                }
            }
        }

        private fun numero(): Int {
            val ini = i
            if (s[i] == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            return s.substring(ini, i).toInt()
        }

        private fun literal(palavra: String, valor: Any?): Any? {
            if (!s.startsWith(palavra, i)) throw IllegalArgumentException("JSON: literal inválido na posição $i")
            i += palavra.length
            return valor
        }
    }
}
