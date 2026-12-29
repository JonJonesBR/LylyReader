@file:Suppress("MaxLineLength")

package com.jonjonesbr.audiobookgen.tts

/**
 * Vozes e artefatos do NeuTTS Mini 1 (Neuphonic), motor "neutts".
 *
 * Licença: NeuTTS Open License 1.1 (grátis para uso não comercial e comercial abaixo de US$ 1M/ano;
 * ver COPYING.EXCEPTION e assets/licencas/NEUTTS-LICENSE.txt).
 * Os pesos GGUF vêm do repositório gated `neuphonic/neutts-mini-1` no Hugging Face usando o token
 * do próprio usuário ou importação local; as vozes fixas `.mtv` vêm do repositório público
 * `neuphonic/neutts` num commit fixo.
 */
internal object NeuTtsVozes {
    const val PACOTE_ID = "neutts-mini-1"
    const val SAMPLE_RATE = 24_000
    const val LICENCA = "NeuTTS Open License 1.1 (< US$ 1M/ano)"
    const val REVISAO_CACHE = "neutts-mini-1-q8-v1"
    const val PREFIXO = "neutts-"

    const val URL_PAGINA_HF = "https://huggingface.co/neuphonic/neutts-mini-1"
    const val URL_TOKENS_HF = "https://huggingface.co/settings/tokens"

    const val COMMIT_REPO = "dfd1c3c88297c190f69ca6b7f7b3431373a211fa"
    const val COMMIT_MODELO_HF = "0d00c58515ae2063ef41a9781a64005a0bab6ed0"

    const val ARQUIVO_BACKBONE = "neutts-backbone-q8_0.gguf"
    const val ARQUIVO_DECODER = "neutts-decoder-q8_0.gguf"
    const val ARQUIVO_ENCODER = "neutts-voice-encoder-q8_0.gguf"
    const val ARQUIVO_SHA256SUMS = "SHA256SUMS"

    /** Estimativa usada na barra de progresso e na Central de Downloads antes do Content-Length real. */
    const val BYTES_ESTIMADOS_BACKBONE = 58_000_000L
    const val BYTES_ESTIMADOS_DECODER = 24_000_000L
    const val BYTES_ESTIMADOS_ENCODER = 51_000_000L
    const val TAMANHO_PACOTE_MB = 82
    const val TAMANHO_ENCODER_MB = 49

    private const val URL_VOZES =
        "https://raw.githubusercontent.com/neuphonic/neutts/$COMMIT_REPO/neutts/voices"
    private const val URL_MODELO_HF =
        "https://huggingface.co/neuphonic/neutts-mini-1/resolve/$COMMIT_MODELO_HF"

    data class Spec(
        val voiceId: String,
        val nome: String,
        /** Código ISO 639-1 passado ao runtime C: "pt", "en" ou "es". */
        val idioma: String,
        /** Tag BCP-47 para o catálogo da UI: "pt-BR", "en-US" ou "es-ES". */
        val languageTag: String,
        val arquivoMtv: String,
        val feminina: Boolean,
        val bytes: Long,
        val sha256: String,
        val transcript: String,
    ) {
        val urlMtv: String get() = "$URL_VOZES/$arquivoMtv"
    }

    val todas: List<Spec> = listOf(
        Spec(
            voiceId = "neutts-ptbr-sofia",
            nome = "Sofia",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "sofia.mtv",
            feminina = true,
            bytes = 82_208L,
            sha256 = "9e86ff5e25ab002020fd31c07bbdfae3a9909e4df8074e5e0473491bff7a53d8",
            transcript = "Os fótons são ainda menores do que as partículas",
        ),
        Spec(
            voiceId = "neutts-ptbr-rafael",
            nome = "Rafael",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "rafael.mtv",
            feminina = false,
            bytes = 80_120L,
            sha256 = "03527b14499caf0c7a2a5f3860605670b00c55a6ffc57b33d8220534bb60ee31",
            transcript = "quilômetros de espessura no lado visível",
        ),
        Spec(
            voiceId = "neutts-en-nora",
            nome = "Nora",
            idioma = "en",
            languageTag = "en-US",
            arquivoMtv = "nora.mtv",
            feminina = true,
            bytes = 88_424L,
            sha256 = "1e4c43d6a50ba9e9f0c074ce9383d772e352a80f75b6c2a681a1a3d8073fb361",
            transcript = "The cell is the basic unit of all living things, and all organisms are",
        ),
        Spec(
            voiceId = "neutts-en-arthur",
            nome = "Arthur",
            idioma = "en",
            languageTag = "en-US",
            arquivoMtv = "arthur.mtv",
            feminina = false,
            bytes = 57_572L,
            sha256 = "695b56bd17746bbe4a361a767b16325086f1c80012b412a7e71ca403f6152b65",
            transcript = "People look, but no one ever finds it.",
        ),
        Spec(
            voiceId = "neutts-es-valeria",
            nome = "Valeria",
            idioma = "es",
            languageTag = "es-ES",
            arquivoMtv = "valeria.mtv",
            feminina = true,
            bytes = 90_380L,
            sha256 = "cd31af6843e7782edeaef8fd7d22e77b96b0254d98ef2aff7705c808411204c2",
            transcript = "cella, que quiere decir cuarto pequeño.",
        ),
        Spec(
            voiceId = "neutts-es-javier",
            nome = "Javier",
            idioma = "es",
            languageTag = "es-ES",
            arquivoMtv = "javier.mtv",
            feminina = false,
            bytes = 82_172L,
            sha256 = "df9b1f828d97fc0dc2b7f80230481dc4ca28b8c43a0f584d05a091a744efe669",
            transcript = "Calificó de «habladuría política y boberías»",
        ),
    )

    val bytesEstimadosPacote: Long =
        BYTES_ESTIMADOS_BACKBONE + BYTES_ESTIMADOS_DECODER + todas.sumOf { it.bytes }

    fun urlModeloHf(arquivo: String): String = "$URL_MODELO_HF/$arquivo"

    fun ehNeuTts(voiceId: String): Boolean = voiceId.startsWith(PREFIXO)

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    fun idiomaCurtoDeTag(languageTag: String): String = when {
        languageTag.startsWith("en", ignoreCase = true) -> "en"
        languageTag.startsWith("es", ignoreCase = true) -> "es"
        else -> "pt"
    }
}
