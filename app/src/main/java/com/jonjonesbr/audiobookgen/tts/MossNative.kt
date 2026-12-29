package com.jonjonesbr.audiobookgen.tts

import java.io.File

internal object MossJni {
    init {
        System.loadLibrary("onnxruntime_supertonic")
        System.loadLibrary("moss_jni")
    }

    external fun convert(dir: ByteArray)
    external fun open(dir: ByteArray): Long
    external fun speak(handle: Long, text: ByteArray, preset: Int, path: ByteArray): FloatArray
    external fun close(handle: Long)
}

private const val LIMITE_MOSS = 150
private const val PAUSA_MOSS = 60
private const val FADE_EMENDA_MS = 4
private const val PAUSA_FRASE_MS = 240
private const val PAUSA_VIRGULA_MS = 120
private const val PAUSA_CURTA_MS = 60
private const val MS_POR_SEGUNDO = 1000

/** Limita a duração de cada decodificação, preferindo cortar nas pausas naturais. */
internal fun trechosMoss(text: String): List<String> {
    val result = mutableListOf<String>()
    var remaining = text.trim()
    while (remaining.length > LIMITE_MOSS) {
        val prefix = remaining.take(LIMITE_MOSS)
        val pause = prefix.indexOfLast { it in ".!?;:," } + 1
        val cut = when {
            pause >= PAUSA_MOSS -> pause
            prefix.any { it.isWhitespace() } -> prefix.indexOfLast { it.isWhitespace() }
            prefix.last().isHighSurrogate() -> prefix.length - 1
            else -> prefix.length
        }
        result += remaining.take(cut).trimEnd()
        remaining = remaining.drop(cut).trimStart()
    }
    if (remaining.isNotEmpty()) result += remaining
    return result
}

private fun pausaAposTrechoMs(trecho: String): Int {
    val ultimo = trecho.trimEnd { it.isWhitespace() || it in "\"'”’»)]" }.lastOrNull()
    return when (ultimo) {
        '.', '!', '?', '…' -> PAUSA_FRASE_MS
        ',', ';', ':' -> PAUSA_VIRGULA_MS
        else -> PAUSA_CURTA_MS
    }
}

/** Une trechos com rampa curta nas bordas internas e pausa proporcional à pontuação. */
internal fun juntarTrechosMoss(
    trechos: List<String>,
    audios: List<FloatArray>,
    sampleRate: Int = MossVozes.SAMPLE_RATE,
): FloatArray {
    require(trechos.size == audios.size)
    if (audios.isEmpty()) return FloatArray(0)
    if (audios.size == 1) return audios.single()

    val pausas = IntArray(audios.size - 1) { idx ->
        (pausaAposTrechoMs(trechos[idx]) * sampleRate) / MS_POR_SEGUNDO
    }
    val output = FloatArray(audios.sumOf { it.size } + pausas.sum())
    val fadeMax = (FADE_EMENDA_MS * sampleRate) / MS_POR_SEGUNDO

    var pos = 0
    for (idx in audios.indices) {
        val parte = audios[idx]
        parte.copyInto(output, pos)
        val fade = minOf(fadeMax, parte.size / 2)
        if (idx > 0 && fade > 0) {
            for (i in 0 until fade) {
                output[pos + i] *= i.toFloat() / fade
            }
        }
        if (idx < audios.lastIndex && fade > 0) {
            val fimInicio = pos + parte.size - fade
            for (i in 0 until fade) {
                output[fimInicio + i] *= (fade - 1 - i).toFloat() / fade
            }
        }
        pos += parte.size
        if (idx < pausas.size) pos += pausas[idx]
    }
    return output
}

/** Acesso serializado pelo serviço isolado. O arquivo de referência nunca sai do aparelho. */
internal class MossNative(private val modelDir: String) : AutoCloseable {
    private var handle = MossJni.open(modelDir.toByteArray())

    fun synthesize(text: String, voice: String): FloatArray {
        check(handle != 0L)
        val preset = MossVozes.spec(voice)?.preset ?: MossVozes.PRESET_CLONE
        val path = if (preset == MossVozes.PRESET_CLONE) {
            require(MossCustomVoices.isCustom(voice) && '/' !in voice)
            val ref = File(File(modelDir).parentFile, "clones/$voice.pcm")
            require(ref.isFile) { "Referência MOSS ausente" }
            ref.absolutePath
        } else ""
        val trechos = trechosMoss(text)
        val parts = trechos.map { MossJni.speak(handle, it.toByteArray(), preset, path.toByteArray()) }
        return juntarTrechosMoss(trechos, parts)
    }

    override fun close() {
        if (handle != 0L) MossJni.close(handle)
        handle = 0L
    }
}
