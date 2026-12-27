package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment

/** Só a primeira síntese após a troca usa o sufixo. O leitor e os índices continuam no parágrafo inteiro. */
internal data class InicioDeFrase(
    val texto: String,
    val inicio: Int,
    val falas: List<VoiceAssignedSegment>?,
) {
    fun progresso(fracao: Float): Float =
        if (inicio == 0) fracao else (inicio + fracao * texto.length) / (inicio + texto.length)

    fun palavra(intervalo: IntRange?): IntRange? =
        if (inicio == 0 || intervalo == null) intervalo else (intervalo.first + inicio)..(intervalo.last + inicio)
}

/** Se o elenco não corresponder ao texto, conserva o plano inteiro para não perder uma fala. */
internal fun iniciarNaFrase(
    texto: String,
    inicio: Int,
    falas: List<VoiceAssignedSegment>?,
): InicioDeFrase {
    val inteiro = InicioDeFrase(texto, 0, falas)
    if (inicio <= 0 || inicio >= texto.length) return inteiro
    val restantes = falas?.let { falasDesde(texto, inicio, it) }
    return if (falas != null && restantes.isNullOrEmpty()) inteiro
    else InicioDeFrase(texto.substring(inicio), inicio, restantes)
}

private fun falasDesde(
    texto: String,
    inicio: Int,
    falas: List<VoiceAssignedSegment>,
): List<VoiceAssignedSegment>? {
    var cursor = 0
    val restantes = mutableListOf<VoiceAssignedSegment>()
    for (fala in falas) {
        val posicao = texto.indexOf(fala.text, cursor)
        if (posicao < 0) return null
        cursor = posicao + fala.text.length
        if (cursor > inicio) {
            val parte = fala.text.drop((inicio - posicao).coerceAtLeast(0)).trimStart()
            if (parte.isNotEmpty()) restantes.add(fala.copy(text = parte))
        }
    }
    return restantes
}
