package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.util.LanguageDetector

/** Contexto em caracteres e silêncio máximo por emenda, repartido entre as duas bordas. */
data class NarracaoV3(
    val brasileira: Boolean = true,
    val contexto: Int = CONTEXTO_MAX,
    val pausaMs: Int = PAUSA_PADRAO
) {
    val assinatura: String
        get() = if (brasileira) "-br1-$contexto-$pausaMs" else ""

    fun limitada() = copy(
        contexto = contexto.coerceIn(CONTEXTO_MIN, CONTEXTO_MAX),
        pausaMs = pausaMs.coerceIn(PAUSA_MIN, PAUSA_MAX)
    )

    // O sufixo -pt força o idioma do motor mesmo em passagens espanholas. O preset segue o texto.
    fun para(voz: String, texto: String): NarracaoV3? =
        if (brasileira && ehVozSupertonicV3(voz) && LanguageDetector.detectLanguageOrNull(texto) == "pt-BR") {
            this
        } else null

    companion object {
        const val CONTEXTO_MIN = 70
        const val CONTEXTO_MAX = 120
        const val PAUSA_MIN = 40
        const val PAUSA_MAX = 800
        const val PAUSA_PADRAO = 280
    }
}

/** Null deixa o acabamento habitual da borda externa. */
data class MargensV3(val inicioMs: Int?, val fimMs: Int?) {
    val assinatura: String get() = "-emenda-${inicioMs ?: 0}-${fimMs ?: 0}"
}
