package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Gestão do bundle legado do motor Kokoro (Sherpa-ONNX) em `filesDir/kokoro/`.
 *
 * O download desse bundle saiu do app: as vozes "kokoro" do catálogo hoje vêm do Paradee
 * (ver [ParadeeModelManager]). O que sobra aqui serve para reconhecer um bundle que já
 * estava no aparelho ([isReady]), medir e apagar o espaço que ele ocupa, e o [sha256Hex]
 * usado pelos outros gerenciadores de modelos.
 *
 * Layout (validação espelha o KokoroTtsEngine):
 *   filesDir/kokoro/{model.onnx, voices.bin, tokens.txt, lexicon-*.txt,
 *                   espeak-ng-data/, .ready}
 */
object KokoroModelManager {
    internal const val BASE_URL = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main"
    private const val ARQUIVO_BUNDLE = "kokoro-multi-lang-v1_0.zip"
    private const val MARKER = ".ready"
    private const val TAMANHO_MIN_ARQUIVO_VALIDO = 500L
    private const val DIR_ESPEAK_DATA = "espeak-ng-data"
    private const val MIN_ARQUIVOS_ESPEAK = 10

    // Espelha o conjunto validado pelo KokoroTtsEngine.isModelDownloaded (bundle v1.0).
    private val ARQUIVOS_OBRIGATORIOS = listOf(
        "model.onnx",
        "voices.bin",
        "tokens.txt",
        "lexicon-us-en.txt",
        "lexicon-gb-en.txt",
        "lexicon-zh.txt"
    )

    /** Bundle baixado, checksum validado e extraído? */
    fun isReady(context: Context): Boolean {
        val dir = dirBundle(context)
        if (!File(dir, MARKER).exists()) return false
        val arquivosOk = ARQUIVOS_OBRIGATORIOS.all { nome ->
            val f = File(dir, nome)
            f.exists() && f.length() >= TAMANHO_MIN_ARQUIVO_VALIDO
        }
        val espeak = File(dir, DIR_ESPEAK_DATA)
        return arquivosOk && espeak.isDirectory && (espeak.list()?.size ?: 0) >= MIN_ARQUIVOS_ESPEAK
    }

    fun dirBundle(context: Context): File = File(context.filesDir, KOKORO_MODEL_DIR)

    fun tamanhoOcupado(context: Context): Long = tamanhoDiretorio(dirBundle(context))

    fun delete(context: Context) {
        val bundle = dirBundle(context)
        if (bundle.exists()) bundle.deleteRecursively()
        val arquivosLegados = listOf(
            File(context.filesDir, ARQUIVO_BUNDLE),
            File(context.filesDir, "$ARQUIVO_BUNDLE.sha256"),
            File(context.filesDir, "$ARQUIVO_BUNDLE.part")
        )
        for (arquivo in arquivosLegados) {
            if (arquivo.exists()) arquivo.delete()
        }
    }

    private fun tamanhoDiretorio(diretorio: File): Long {
        if (!diretorio.exists()) return 0L
        return diretorio.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}

/** SHA-256 (hex, minúsculo) de um arquivo, lido em streaming. Função pura — testável. */
internal fun sha256Hex(arquivo: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    arquivo.inputStream().buffered().use { input ->
        val buffer = ByteArray(BUFFER_SHA)
        var bytesRead: Int
        while (input.read(buffer).also { bytesRead = it } != -1) {
            digest.update(buffer, 0, bytesRead)
        }
    }
    val bytes = digest.digest()
    val hex = CharArray(bytes.size * 2)
    for ((i, b) in bytes.withIndex()) {
        val v = b.toInt() and MASCARA_BYTE
        hex[i * 2] = DIGITS_HEX[v ushr DESLOCAMENTO_NIBBLE_ALTO]
        hex[i * 2 + 1] = DIGITS_HEX[v and MASCARA_NIBBLE]
    }
    return String(hex)
}

private const val BUFFER_SHA = 65_536
private const val MASCARA_BYTE = 0xFF
private const val MASCARA_NIBBLE = 0x0F
private const val DESLOCAMENTO_NIBBLE_ALTO = 4
private val DIGITS_HEX = "0123456789abcdef".toCharArray()
