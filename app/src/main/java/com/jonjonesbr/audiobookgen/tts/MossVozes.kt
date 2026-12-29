package com.jonjonesbr.audiobookgen.tts

/** Vozes PT-BR dos pacotes MOSS Nano. */
internal object MossVozes {
    const val PACOTE_ID = "moss-ptbr"
    const val PACOTE_IASMIN = "moss-ptbr-iasmin"
    const val PREFIXO = "moss-ptbr-"
    const val SAMPLE_RATE = 24000
    const val PRESET_CONTINUACAO = -1
    const val PRESET_CLONE = 0
    const val LICENCA = "Apache-2.0 · referências CML-TTS (CC-BY-4.0)"
    const val LICENCA_IASMIN = "Apache-2.0"

    data class Spec(
        val voiceId: String,
        val nome: String,
        val feminina: Boolean,
        val pacoteId: String = PACOTE_ID,
        val preset: Int = 1,
    )

    @Suppress("MagicNumber") // Índices 1..4 correspondem às linhas de referência em prompts.txt.
    val vozes4 = listOf(
        Spec("moss-ptbr-1", "Camila", true, PACOTE_ID, 1),
        Spec("moss-ptbr-2", "Lucas", false, PACOTE_ID, 2),
        Spec("moss-ptbr-3", "Beatriz", true, PACOTE_ID, 3),
        Spec("moss-ptbr-4", "Henrique", false, PACOTE_ID, 4),
    )

    val vozesIasmin = listOf(
        Spec(PACOTE_IASMIN, "Iasmin", true, PACOTE_IASMIN, PRESET_CONTINUACAO),
    )

    val todas = vozes4 + vozesIasmin

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }
    fun aceita(voiceId: String): Boolean = spec(voiceId) != null || MossCustomVoices.isCustom(voiceId)
    fun pacoteDaVoz(voiceId: String): String = spec(voiceId)?.pacoteId ?: PACOTE_ID
    fun licencaDoPacote(pacoteId: String): String = if (pacoteId == PACOTE_IASMIN) LICENCA_IASMIN else LICENCA
}
