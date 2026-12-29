package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Referências de clonagem MOSS, mantidas no armazenamento privado do aparelho. */
object MossCustomVoices {
    const val PREFIX = "moss-ptbr-clone-"
    const val MIN_SECONDS = 3
    const val MAX_SECONDS = 8
    const val SAMPLE_RATE = 48_000

    data class Voice(val id: String, val name: String, val createdAt: Long)

    fun isCustom(id: String): Boolean {
        if (!id.startsWith(PREFIX)) return false
        val uuid = id.removePrefix(PREFIX)
        return runCatching { UUID.fromString(uuid).toString() == uuid }.getOrDefault(false)
    }
    fun dir(context: Context) = File(context.filesDir, "moss/clones")
    fun file(context: Context, id: String): File? =
        File(dir(context), "$id.pcm").takeIf { isCustom(id) && it.isFile }

    @Synchronized
    fun list(context: Context): List<Voice> {
        val index = File(dir(context), "index.json")
        if (!index.isFile) return emptyList()
        return runCatching {
            val json = JSONArray(index.readText(Charsets.UTF_8))
            (0 until json.length()).mapNotNull { i ->
                val item = json.getJSONObject(i)
                Voice(item.getString("id"), item.getString("name"), item.optLong("created"))
                    .takeIf { file(context, it.id) != null }
            }
        }.getOrDefault(emptyList())
    }

    /** Importa WAV PCM16 mono a 24 kHz, limita a 8 s e converte para PCM16 mono a 48 kHz. */
    @Synchronized
    fun add(context: Context, name: String, wav24k: File): Voice {
        val pcm = pcm48kDeReferencia(wav24k.readBytes())
        val id = PREFIX + UUID.randomUUID().toString()
        dir(context).mkdirs()
        File(dir(context), "$id.pcm").writeBytes(pcm)
        val voice = Voice(id, name.trim().ifEmpty { "Voz clonada" }, System.currentTimeMillis())
        save(context, list(context) + voice)
        return voice
    }

    @Suppress("MagicNumber") // Offsets do cabeçalho PCM RIFF de 44 bytes produzido por VoiceReferenceAudio.
    internal fun pcm48kDeReferencia(bytes: ByteArray): ByteArray {
        require(bytes.size > 44 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") {
            "Referência WAV inválida"
        }
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = header.getShort(22).toInt()
        val rate = header.getInt(24)
        val bitsPerSample = header.getShort(34).toInt()
        require(rate == 24_000 && channels == 1 && bitsPerSample == 16 && header.getShort(20).toInt() == 1) {
            "A referência deve ser PCM16 mono a 24 kHz"
        }
        val available = (bytes.size - 44) / 2
        val count = minOf(available, MAX_SECONDS * 24_000)
        require(count >= MIN_SECONDS * 24_000) { "A referência precisa ter pelo menos 3 segundos" }
        val sampleBuffer = ByteBuffer.wrap(bytes, 44, count * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = ShortArray(count).also(sampleBuffer::get)
        val output = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in samples.indices) {
            val a = samples[i].toInt()
            val b = samples.getOrElse(i + 1) { samples[i] }.toInt()
            output.putShort(a.toShort())
            output.putShort(((a + b) / 2).toShort())
        }
        return output.array()
    }

    @Synchronized
    fun rename(context: Context, id: String, name: String) {
        save(context, list(context).map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it })
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        if (!isCustom(id)) return
        File(dir(context), "$id.pcm").delete()
        save(context, list(context).filterNot { it.id == id })
    }

    private fun save(context: Context, voices: List<Voice>) {
        val json = JSONArray()
        voices.forEach { json.put(JSONObject().put("id", it.id).put("name", it.name).put("created", it.createdAt)) }
        dir(context).mkdirs()
        File(dir(context), "index.json").writeText(json.toString(), Charsets.UTF_8)
    }
}
