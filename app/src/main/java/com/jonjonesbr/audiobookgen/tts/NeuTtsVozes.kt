@file:Suppress("MaxLineLength")

package com.jonjonesbr.audiobookgen.tts

/**
 * Vozes e artefatos do NeuTTS Mini 1 (Neuphonic), motor "neutts".
 *
 * Licença: NeuTTS Open License 1.1 (grátis para uso não comercial e comercial abaixo de US$ 1M/ano;
 * ver COPYING.EXCEPTION e assets/licencas/NEUTTS-LICENSE.txt).
 * Os pesos GGUF vêm do repositório gated `neuphonic/neutts-mini-1` no Hugging Face usando o token
 * do próprio usuário ou importação local; as vozes PT-BR curadas `.mtv` vêm embutidas nos assets
 * do APK (`neutts-voices/`), e as demais vozes fixas `.mtv` vêm do repositório público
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
        /** Caminho relativo em `assets/` quando o perfil `.mtv` é embutido no APK. */
        val assetMtv: String? = null,
    ) {
        val embutidaNoApk: Boolean get() = assetMtv != null
        val urlMtv: String? get() = if (assetMtv == null) "$URL_VOZES/$arquivoMtv" else null
    }

    val todas: List<Spec> = listOf(
        Spec(
            voiceId = "neutts-ptbr-camila",
            nome = "Camila",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "camila.mtv",
            feminina = true,
            bytes = 145_856L,
            sha256 = "234a842eeb16ddad981e4adf4eba5a3d2fe35e6388ebcf8f934e5e8714fb51ad",
            transcript = "Mas, imediatamente, se endireitou sobre os pés mal seguros e ainda dormentes.",
            assetMtv = "neutts-voices/camila.mtv",
        ),
        Spec(
            voiceId = "neutts-ptbr-lara",
            nome = "Lara",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "lara.mtv",
            feminina = true,
            bytes = 158_216L,
            sha256 = "d6db0eda96a3f5262cb4b5284d12bf50670395735aa3352411e117e1b5195303",
            transcript = "Os pensamentos mais são os filhos da treva: fogem, quando a brilhar, no horizonte se eleva.",
            assetMtv = "neutts-voices/lara.mtv",
        ),
        Spec(
            voiceId = "neutts-ptbr-bianca",
            nome = "Bianca",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "bianca.mtv",
            feminina = true,
            bytes = 115_052L,
            sha256 = "5b62c59db866bbba58b514d955777458be30b7111b4408002ac2eff111117e6d",
            transcript = "Outro dia vim preparar a horta, que estava toda abandonada.",
            assetMtv = "neutts-voices/bianca.mtv",
        ),
        Spec(
            voiceId = "neutts-ptbr-bruno",
            nome = "Bruno",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "bruno.mtv",
            feminina = false,
            bytes = 137_660L,
            sha256 = "b866d84149baec28f268f3e639792e34ef482940ec03b52710221236433f41ee",
            transcript = "O prado era imenso, os extremos escapavam já na primeira solução de crepúsculo.",
            assetMtv = "neutts-voices/bruno.mtv",
        ),
        Spec(
            voiceId = "neutts-ptbr-lucas",
            nome = "Lucas",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "lucas.mtv",
            feminina = false,
            bytes = 199_268L,
            sha256 = "7beef20979c36c1a4538637ac60f3f834e32e7458cbaa227165b4e7699877847",
            transcript = "Avolumando-se, tudo arrastando, tudo vencendo, até que um dia seja um perene preamar de bondade e doçura?",
            assetMtv = "neutts-voices/lucas.mtv",
        ),
        Spec(
            voiceId = "neutts-ptbr-mateus",
            nome = "Mateus",
            idioma = "pt",
            languageTag = "pt-BR",
            arquivoMtv = "mateus.mtv",
            feminina = false,
            bytes = 168_496L,
            sha256 = "acd2bc8c95106db1a0f5aac685c5b9e3a3cf8aaaf515b4943526c91315224cc8",
            transcript = "Entretanto, a moça, desde que se viu observada tão de perto, fugiu arrebatadamente para o interior da casa.",
            assetMtv = "neutts-voices/mateus.mtv",
        ),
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

    val bytesVozesRemotas: Long = todas.filterNot { it.embutidaNoApk }.sumOf { it.bytes }

    val bytesEstimadosPacote: Long =
        BYTES_ESTIMADOS_BACKBONE + BYTES_ESTIMADOS_DECODER + bytesVozesRemotas

    fun urlModeloHf(arquivo: String): String = "$URL_MODELO_HF/$arquivo"

    fun ehNeuTts(voiceId: String): Boolean = voiceId.startsWith(PREFIXO)

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    fun idiomaCurtoDeTag(languageTag: String): String = when {
        languageTag.startsWith("en", ignoreCase = true) -> "en"
        languageTag.startsWith("es", ignoreCase = true) -> "es"
        else -> "pt"
    }
}
