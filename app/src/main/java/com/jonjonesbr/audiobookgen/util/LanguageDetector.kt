package com.jonjonesbr.audiobookgen.util

import com.jonjonesbr.audiobookgen.domain.Paragrafo

/**
 * Detecta o idioma provável de um texto por análise de palavras comuns.
 * Suporta: português, inglês, espanhol.
 */
object LanguageDetector {
    const val TAMANHO_AMOSTRA = 500

    // Amostra do miolo do livro: mais longa, para ter palavras de sobra sem cabeçalho e licença.
    private const val TAMANHO_AMOSTRA_LIVRO = 4000

    private val PT_WORDS = setOf(
        "o", "a", "de", "que", "é", "em", "para", "um", "com", "não",
        "uma", "por", "do", "da", "e", "à", "se", "na", "este", "aquele",
        "ou", "seja", "como", "mas", "foi", "ao", "ele", "os", "das"
    )

    private val EN_WORDS = setOf(
        "the", "a", "is", "and", "in", "to", "of", "for", "be", "have",
        "that", "it", "you", "this", "but", "his", "by", "from", "they", "are"
    )

    private val ES_WORDS = setOf(
        "el", "la", "de", "que", "y", "a", "en", "un", "ser", "se",
        "no", "haber", "por", "con", "su", "para", "es", "una", "o", "este"
    )

    // \p{L}/\p{N} (property escapes Unicode) em vez de \w/\W: \w é ASCII-only por padrão em
    // Java/Kotlin ([a-zA-Z0-9_]) — palavras acentuadas (ex.: "não", "é") ficavam fragmentadas
    // nas letras acentuadas ("não" virava "n"+"o"), perdendo o sinal mais forte de pt-BR/es-ES
    // na pontuação. A flag inline (?U) resolvia isso na JVM de desktop, mas quebrava a
    // inicialização deste objeto em runtime real no Android (ART) — \p{L}/\p{N} são
    // Unicode-aware por definição, sem depender de nenhuma flag, e funcionam nos dois.
    private val PALAVRA = java.util.regex.Pattern.compile("[\\p{L}\\p{N}]+")

    fun detectLanguage(text: String, sampleSize: Int = TAMANHO_AMOSTRA): String =
        identificar(text, sampleSize, exigirVencedor = false) ?: "pt-BR"

    /** No seletor, um empate não deve substituir o idioma da voz do livro. */
    fun idiomaParaVoz(text: String): String? = identificar(text, TAMANHO_AMOSTRA, exigirVencedor = true)

    /**
     * Idioma do livro pela amostra do miolo (começo e fim costumam ser cabeçalho e licença em inglês).
     * Mesmo critério de [idiomaParaVoz]: sem vencedor único, null.
     */
    fun idiomaDoLivro(text: String): String? {
        val inicio = ((text.length - TAMANHO_AMOSTRA_LIVRO) / 2).coerceAtLeast(0)
        val miolo = text.substring(inicio, minOf(inicio + TAMANHO_AMOSTRA_LIVRO, text.length))
        return identificar(miolo, TAMANHO_AMOSTRA_LIVRO, exigirVencedor = true)
    }

    /** Mesma fatia central de joinToString("\n"), sem criar o texto de todo o livro na tela. */
    internal fun amostraDoMiolo(paragrafos: List<Paragrafo>): String {
        if (paragrafos.isEmpty()) return ""
        val tamanho = paragrafos.sumOf { it.texto.length } + paragrafos.lastIndex
        val inicio = ((tamanho - TAMANHO_AMOSTRA_LIVRO) / 2).coerceAtLeast(0)
        val fim = minOf(inicio + TAMANHO_AMOSTRA_LIVRO, tamanho)
        val amostra = StringBuilder(fim - inicio)
        var offset = 0
        for (p in paragrafos) {
            val proximo = offset + p.texto.length
            if (proximo > inicio) amostra.append(p.texto, maxOf(0, inicio - offset), minOf(proximo, fim) - offset)
            if (proximo in inicio until fim) amostra.append('\n')
            offset = proximo + 1
            if (offset >= fim) break
        }
        return amostra.toString()
    }

    private fun identificar(text: String, sampleSize: Int, exigirVencedor: Boolean): String? {
        val words = PALAVRA.matcher(text.take(sampleSize).lowercase())

        var ptScore = 0
        var enScore = 0
        var esScore = 0

        while (words.find()) {
            val word = words.group()
            if (word in PT_WORDS) ptScore++
            if (word in EN_WORDS) enScore++
            if (word in ES_WORDS) esScore++
        }

        val maior = maxOf(ptScore, enScore, esScore)
        val empate = exigirVencedor && intArrayOf(ptScore, enScore, esScore).count { it == maior } > 1
        val pontuacaoInsuficiente = exigirVencedor && maior < 2
        if (maior == 0 || empate || pontuacaoInsuficiente) {
            return null
        }
        return when (maior) {
            ptScore -> "pt-BR"
            enScore -> "en-US"
            esScore -> "es-ES"
            else -> "pt-BR" // default
        }
    }

    /**
     * Como [detectLanguage], mas devolve null quando nenhuma palavra da amostra pertence às listas
     * (sem evidência de idioma). Mesmo critério de amostra; o resultado, quando não é null, é igual
     * ao de [detectLanguage].
     */
    fun detectLanguageOrNull(text: String, sampleSize: Int = TAMANHO_AMOSTRA): String? =
        identificar(text, sampleSize, exigirVencedor = false)
}
