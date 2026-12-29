package com.jonjonesbr.audiobookgen.domain

/** Blocos sintetizados (pasta do job), lotes da junção, `_lote*` da junção hierárquica e o temporário da saída. */
private const val COPIAS_NO_PICO = 4L

/** Edge, Gemini e OpenRouter guardam ainda uma cópia dos blocos no cache de áudio. */
private const val COPIAS_NO_PICO_COM_CACHE = 5L
private const val BYTES_POR_SEGUNDO_EDGE = 6_000L
private const val BYTES_POR_SEGUNDO_ELEVENLABS = 16_000L

/** WAV PCM 16-bit mono: 24 kHz (local, Gemini e OpenRouter) e 44,1 kHz (Supertonic). */
private const val BYTES_POR_SEGUNDO_WAV = 48_000L
private const val BYTES_POR_SEGUNDO_SUPERTONIC = 88_200L

enum class SituacaoDeEspaco { SUFICIENTE, RISCO, INSUFICIENTE, DESCONHECIDO }

/** Taxa dos blocos gravados por essa [voz] no [motor] efetivo. */
internal fun bytesPorSegundoDoBloco(voz: String, motor: String): Long = when {
    motor == "edge" || motor == "azure" -> BYTES_POR_SEGUNDO_EDGE
    motor == "elevenlabs" || motor == "openai" -> BYTES_POR_SEGUNDO_ELEVENLABS
    voz.startsWith("supertonic-") -> BYTES_POR_SEGUNDO_SUPERTONIC
    else -> BYTES_POR_SEGUNDO_WAV
}

/** Quantas cópias do áudio bruto coexistem no pico, conforme o [motor] efetivo. */
internal fun copiasNoPico(motor: String): Long = when (motor) {
    "edge", "gemini", "openrouter" -> COPIAS_NO_PICO_COM_CACHE
    else -> COPIAS_NO_PICO
}

/**
 * Espaço que a conversão pode ocupar no armazenamento do app antes de terminar (o pico, não o arquivo final), em
 * bytes; null sem duração. Satura em [Long.MAX_VALUE] em vez de estourar.
 *
 * A compressão para AAC e a cópia para Downloads vêm depois de o job ser apagado e ocupam menos. Pastas escolhidas
 * pelo usuário (SAF) não entram: o espaço delas é de outro provedor.
 */
internal fun picoDaConversao(duracaoSegundos: Long?, bytesPorSegundo: Long, copias: Long): Long? {
    if (duracaoSegundos == null || duracaoSegundos <= 0L || bytesPorSegundo <= 0L) return null
    return multiplicarSaturado(multiplicarSaturado(duracaoSegundos, bytesPorSegundo), copias)
}

/** Para fatores positivos. */
private fun multiplicarSaturado(a: Long, b: Long): Long = if (a > Long.MAX_VALUE / b) Long.MAX_VALUE else a * b

/**
 * [minimo] é o que a conversão precisa com certeza: só abaixo dele a insuficiência é comprovada. A [previsto] é
 * estimativa e, abaixo dela, há apenas risco. Ainda não há mínimo comprovado: nenhum chamador passa [minimo],
 * então o app só alerta e nunca devolve [SituacaoDeEspaco.INSUFICIENTE].
 */
internal fun classificarEspaco(livre: Long?, previsto: Long?, minimo: Long? = null): SituacaoDeEspaco = when {
    livre == null || livre < 0L -> SituacaoDeEspaco.DESCONHECIDO
    minimo != null && livre < minimo -> SituacaoDeEspaco.INSUFICIENTE
    previsto == null -> SituacaoDeEspaco.DESCONHECIDO
    livre < previsto -> SituacaoDeEspaco.RISCO
    else -> SituacaoDeEspaco.SUFICIENTE
}
