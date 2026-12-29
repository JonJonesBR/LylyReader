package com.jonjonesbr.audiobookgen.tts

/** Vozes demonstrativas PT-BR do pacote MOSS Nano. */
internal object MossVozes {
    const val PACOTE_ID = "moss-ptbr"
    const val PREFIXO = "moss-ptbr-"
    const val SAMPLE_RATE = 24000
    const val LICENCA = "Apache-2.0"
    data class Spec(val voiceId: String, val nome: String, val feminina: Boolean)
    val todas = listOf(Spec("moss-ptbr-1", "Ava", true), Spec("moss-ptbr-2", "Adam", false))
    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }
    fun aceita(voiceId: String): Boolean = spec(voiceId) != null || MossCustomVoices.isCustom(voiceId)
}
