package com.jonjonesbr.audiobookgen.tts

/**
 * Vozes do Tiny-Voca PT-BR (~21 MB por pacote), em dois pacotes que usam o mesmo motor nativo:
 * `tinyvoca-haple` (Apache-2.0, fonemas pelo espeak-ng) e `tinyvoca-semfence` (CC BY 4.0, fonemas pelo
 * dizione-ptbr em Kotlin). Cada pacote traz duas vozes, escolhidas pelo índice no modelo.
 */
internal object TinyVocaVozes {
    const val PACOTE_HAPLE = "tinyvoca-haple"
    const val PACOTE_SEMFENCE = "tinyvoca-semfence"
    const val SAMPLE_RATE = 24_000
    const val BYTES_POR_PACOTE = 21_000_000L
    const val TAMANHO_DOWNLOAD_MB = 21

    val PACOTES: List<String> = listOf(PACOTE_HAPLE, PACOTE_SEMFENCE)

    /** Um pacote baixável: pasta no aparelho, URL de origem e arquivos (o ONNX tem SHA-256 fixo no código). */
    data class Pacote(
        val id: String,
        val subdir: String,
        val urlBase: String,
        val modelo: String,
        val sha256Modelo: String,
        val arquivos: List<String>,
        val revisaoCache: String,
        val licenca: String,
        val usaEspeak: Boolean,
    )

    data class Spec(
        val voiceId: String,
        val pacoteId: String,
        val indiceVoz: Int,
        val nomePtBr: String,
    )

    const val ARQUIVO_SHA256SUMS = "SHA256SUMS"
    private const val RAIZ = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/tiny-voca"

    val pacotes: List<Pacote> = listOf(
        Pacote(
            id = PACOTE_HAPLE,
            subdir = "tinyvoca/haple",
            urlBase = "$RAIZ/haple",
            modelo = "tiny-voca-ptbr.onnx",
            sha256Modelo = "f6819ce8cd6eebf5cee2f5a9911c017fe348373fcb1dd42fe56ef885561eecde",
            arquivos = listOf(
                "tiny-voca-ptbr.onnx", "tiny-voca-ptbr.json", "voices.json", "LICENSE", "NOTICE", ARQUIVO_SHA256SUMS,
            ),
            revisaoCache = "tinyvoca-haple-1-espeak1.52.0",
            licenca = "Apache-2.0",
            usaEspeak = true,
        ),
        Pacote(
            id = PACOTE_SEMFENCE,
            subdir = "tinyvoca/semfence",
            urlBase = "$RAIZ/semfence",
            modelo = "model.onnx",
            sha256Modelo = "0ac1ffc83e508973513182ed79d4626556e35bcffcccd99ee066dde6d2c77e5b",
            arquivos = listOf("model.onnx", "model.json", "LICENSE", "NOTICE", ARQUIVO_SHA256SUMS),
            revisaoCache = "tinyvoca-semfence-1-dizione",
            licenca = "CC-BY-4.0",
            usaEspeak = false,
        ),
    )

    val todas: List<Spec> = listOf(
        Spec("tinyvoca-haple-f", PACOTE_HAPLE, 0, "Tiny-Voca Haple (feminina)"),
        Spec("tinyvoca-haple-m", PACOTE_HAPLE, 1, "Tiny-Voca Haple (masculina)"),
        Spec("tinyvoca-semfence-f", PACOTE_SEMFENCE, 0, "Tiny-Voca SemFence (feminina)"),
        Spec("tinyvoca-semfence-m", PACOTE_SEMFENCE, 1, "Tiny-Voca SemFence (masculina)"),
    )

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    fun ehTinyVoca(voiceId: String): Boolean = spec(voiceId) != null

    fun pacote(pacoteId: String): Pacote? = pacotes.firstOrNull { it.id == pacoteId }

    fun pacoteDaVoz(voiceId: String): String? = spec(voiceId)?.pacoteId

    fun bytesDoPacote(pacoteId: String): Long = if (pacote(pacoteId) != null) BYTES_POR_PACOTE else 0L

    fun revisaoCache(voiceId: String): String? = pacoteDaVoz(voiceId)?.let { pacote(it)?.revisaoCache }
}
