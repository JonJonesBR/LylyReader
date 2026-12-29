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

/** Acesso serializado pelo serviço isolado. O arquivo de referência nunca sai do aparelho. */
internal class MossNative(private val modelDir: String) : AutoCloseable {
    private var handle = MossJni.open(modelDir.toByteArray())

    fun synthesize(text: String, voice: String): FloatArray {
        check(handle != 0L)
        val preset = when (voice) {
            "moss-ptbr-1" -> 1
            "moss-ptbr-2" -> 2
            else -> 0
        }
        val path = if (preset == 0) {
            require(MossCustomVoices.isCustom(voice) && '/' !in voice)
            val ref = File(File(modelDir).parentFile, "clones/$voice.pcm")
            require(ref.isFile) { "Referência MOSS ausente" }
            ref.absolutePath
        } else ""
        val parts = trechosMoss(text).map { MossJni.speak(handle, it.toByteArray(), preset, path.toByteArray()) }
        if (parts.size == 1) return parts.single()
        val output = FloatArray(parts.sumOf { it.size })
        var start = 0
        for (part in parts) {
            part.copyInto(output, start)
            start += part.size
        }
        return output
    }

    override fun close() {
        if (handle != 0L) MossJni.close(handle)
        handle = 0L
    }
}
