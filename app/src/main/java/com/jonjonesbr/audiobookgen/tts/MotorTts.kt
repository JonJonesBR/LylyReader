package com.jonjonesbr.audiobookgen.tts

/**
 * Motores de síntese de voz do app. O [id] é exatamente o valor já salvo nas preferências e usado
 * nos ids de voz, então não pode mudar. Centraliza os metadados comuns de cada motor (pipeline de
 * orações, exigência de rede e prefixos de voz) para evitar listas paralelas fora de sincronia.
 */
enum class MotorTts(
    val id: String,
    val usaPipelineDeOracoes: Boolean,
    val exigeRede: Boolean,
) {
    ONNX("onnx", usaPipelineDeOracoes = true, exigeRede = false),
    KOKORO("kokoro", usaPipelineDeOracoes = true, exigeRede = false),
    POCKET("pocket", usaPipelineDeOracoes = true, exigeRede = false),
    PHONON("phonon", usaPipelineDeOracoes = true, exigeRede = false),
    NEUTTS("neutts", usaPipelineDeOracoes = true, exigeRede = false),
    MOSS("moss", usaPipelineDeOracoes = true, exigeRede = false),
    ZONOS("zonos", usaPipelineDeOracoes = true, exigeRede = false),
    POKKA("pokka", usaPipelineDeOracoes = true, exigeRede = false),
    ANDROID("android", usaPipelineDeOracoes = false, exigeRede = false),
    ELEVENLABS("elevenlabs", usaPipelineDeOracoes = false, exigeRede = true),
    OPENAI("openai", usaPipelineDeOracoes = false, exigeRede = true),
    AZURE("azure", usaPipelineDeOracoes = false, exigeRede = true),
    EDGE("edge", usaPipelineDeOracoes = false, exigeRede = true),
    GEMINI("gemini", usaPipelineDeOracoes = false, exigeRede = true);

    companion object {
        private val PREFIXOS_VOZ: List<Pair<String, MotorTts>> = listOf(
            "supertonic-" to ONNX,
            "kokoro-" to KOKORO,
            "tinyvoca-" to KOKORO,
            "kitten-" to KOKORO,
            "byom-" to KOKORO,
            "mms-por::" to KOKORO,
            "pocket-" to POCKET,
            "phonon-" to PHONON,
            "pokka-" to POKKA,
            "zonos3-" to ZONOS,
            "moss-ptbr-" to MOSS,
            "neutts-" to NEUTTS,
            "elevenlabs-" to ELEVENLABS,
            "openai-" to OPENAI,
            "azure-" to AZURE,
        )

        /** Motor com esse id salvo, ou null quando não é um motor conhecido (ex.: motor Python). */
        fun deId(id: String): MotorTts? = values().firstOrNull { it.id == id }

        /** Motor inferido pelo prefixo do id da voz, ou null quando depende do motor salvo (Edge/Gemini/Android). */
        fun porPrefixoDeVoz(voiceId: String): MotorTts? =
            PREFIXOS_VOZ.firstOrNull { (prefixo, _) -> voiceId.startsWith(prefixo) }?.second
    }
}
