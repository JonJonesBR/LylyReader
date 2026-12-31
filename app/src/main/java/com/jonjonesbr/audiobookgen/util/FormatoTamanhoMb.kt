package com.jonjonesbr.audiobookgen.util

import java.util.Locale

/**
 * Tamanho em MB para exibir com o separador decimal do idioma.
 * O valor chega com ponto ("12.5", formato do Python e do ConversionWorker) e só muda na exibição.
 * Texto que não é número (vazio, "?") volta como veio.
 */
fun tamanhoMbParaExibir(valor: String, locale: Locale): String {
    val numero = valor.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return valor
    return String.format(locale, "%.1f", numero)
}
