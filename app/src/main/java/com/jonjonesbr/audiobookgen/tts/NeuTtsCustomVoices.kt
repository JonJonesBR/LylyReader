package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Vozes clonadas do NeuTTS Mini 1 salvas localmente em `filesDir/neutts/clones/`.
 * Cada voz gera um arquivo `.mtv` (~90 KB) criado pelo encoder nativo; após a criação,
 * o encoder não precisa ser carregado na síntese.
 */
object NeuTtsCustomVoices {
    const val PREFIX = "neutts-clone-"
    const val MIN_SECONDS = 3
    const val MAX_SECONDS = 20
    const val SAMPLE_RATE = 24_000
    const val WARN_SHORT = 1 shl 0
    const val WARN_LONG = 1 shl 1
    const val WARN_EDGE_NOISE = 1 shl 2
    const val WARN_TIMING = 1 shl 3
    const val WARN_TRANSCRIPT = 1 shl 4
    const val WARN_NOISY = 1 shl 5
    const val WARN_PHONE = 1 shl 6
    const val WARN_ECHO = 1 shl 7

    private const val SUBDIR = "neutts/clones"
    private const val MAGIC_RIFF_LEN = 4
    private const val WAV_HEADER_BYTES = 44
    private const val OFFSET_FORMAT = 20
    private const val OFFSET_CHANNELS = 22
    private const val OFFSET_RATE = 24
    private const val OFFSET_BITS = 34
    private const val BITS_PCM16 = 16
    private const val ESCALA_PCM16 = 32_768f

    data class Voice(
        val id: String,
        val name: String,
        val transcript: String,
        val languageTag: String,
        val createdAt: Long,
    ) {
        val codigoIdioma: String
            get() = when {
                languageTag.startsWith("en", ignoreCase = true) -> "en"
                languageTag.startsWith("es", ignoreCase = true) -> "es"
                else -> "pt"
            }
    }

    data class ResultadoCriacao(val voice: Voice, val avisosBitmask: Int)

    fun isCustom(id: String): Boolean {
        val uuid = id.removePrefix(PREFIX)
        return id.startsWith(PREFIX) && runCatching { UUID.fromString(uuid).toString() == uuid }.getOrDefault(false)
    }

    fun dir(context: Context): File = File(context.filesDir, SUBDIR)

    fun file(context: Context, id: String): File? =
        File(dir(context), "$id.mtv").takeIf { isCustom(id) && it.isFile && it.length() > 0L }

    @Synchronized
    fun find(context: Context, id: String): Voice? = list(context).firstOrNull { it.id == id }

    @Synchronized
    fun list(context: Context): List<Voice> {
        val index = File(dir(context), "index.json")
        if (!index.isFile) return emptyList()
        return runCatching {
            val json = JSONArray(index.readText(Charsets.UTF_8))
            (0 until json.length()).mapNotNull { i ->
                val item = json.getJSONObject(i)
                Voice(
                    id = item.getString("id"),
                    name = item.getString("name"),
                    transcript = item.optString("transcript", ""),
                    languageTag = item.optString("languageTag", "pt-BR"),
                    createdAt = item.optLong("created"),
                ).takeIf { it.transcript.isNotBlank() && file(context, it.id) != null }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Cria um perfil `.mtv` no processo isolado `:neutts` usando `neutts-voice-encoder-q8_0.gguf`,
     * a referência WAV PCM16 mono 24 kHz e a transcrição exata falada no áudio.
     */
    suspend fun create(
        context: Context,
        name: String,
        transcript: String,
        languageTag: String,
        wav24k: File,
    ): ResultadoCriacao {
        val transcricaoLimpa = transcript.trim()
        require(transcricaoLimpa.isNotEmpty()) { "Informe a transcrição exata da gravação." }
        // Valida o cabeçalho/duração antes de cruzar o IPC.
        wav24kParaFloats(wav24k.readBytes())
        val id = PREFIX + UUID.randomUUID().toString()
        val destino = File(dir(context), "$id.mtv")
        destino.parentFile?.mkdirs()
        val codigoIdioma = when {
            languageTag.startsWith("en", ignoreCase = true) -> "en"
            languageTag.startsWith("es", ignoreCase = true) -> "es"
            else -> "pt"
        }
        val resultado = NeuTtsProcessClient.createVoice(context, wav24k, transcricaoLimpa, codigoIdioma, destino)
        if (resultado.erro != null) {
            destino.delete()
            error(resultado.erro)
        }
        val voice = Voice(
            id = id,
            name = name.trim().ifEmpty { "Voz clonada" },
            transcript = transcricaoLimpa,
            languageTag = languageTag,
            createdAt = System.currentTimeMillis(),
        )
        synchronized(this) { salvarIndiceNeuTts(context, list(context) + voice) }
        return ResultadoCriacao(voice, resultado.avisosBitmask)
    }

    internal fun wav24kParaFloats(bytes: ByteArray): FloatArray {
        require(bytes.size > WAV_HEADER_BYTES && String(bytes, 0, MAGIC_RIFF_LEN, Charsets.US_ASCII) == "RIFF") {
            "Referência WAV inválida"
        }
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val format = header.getShort(OFFSET_FORMAT).toInt()
        val channels = header.getShort(OFFSET_CHANNELS).toInt()
        val rate = header.getInt(OFFSET_RATE)
        val bitsPerSample = header.getShort(OFFSET_BITS).toInt()
        require(format == 1 && channels == 1 && rate == SAMPLE_RATE && bitsPerSample == BITS_PCM16) {
            "A referência deve ser PCM16 mono a 24 kHz"
        }
        val disponiveis = (bytes.size - WAV_HEADER_BYTES) / 2
        val quantidade = minOf(disponiveis, MAX_SECONDS * SAMPLE_RATE)
        require(quantidade >= MIN_SECONDS * SAMPLE_RATE) {
            "A referência precisa ter pelo menos $MIN_SECONDS segundos"
        }
        val amostras = ByteBuffer.wrap(bytes, WAV_HEADER_BYTES, quantidade * 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        return FloatArray(quantidade) { (amostras.get().toFloat() / ESCALA_PCM16).coerceIn(-1f, 1f) }
    }

    internal fun descreverAvisos(bitmask: Int): List<String> = buildList {
        if (bitmask and WARN_SHORT != 0) add("Gravação curta (menos de 3 s): a semelhança pode ficar menor.")
        if (bitmask and WARN_LONG != 0) add("Gravação longa (mais de 15 s): cada frase levará mais tempo.")
        if (bitmask and WARN_EDGE_NOISE != 0) add("Há ruído logo antes da primeira ou após a última palavra.")
        if (bitmask and WARN_TIMING != 0) add("Os tempos palavra a palavra podem ficar menos precisos nesta voz.")
        if (bitmask and WARN_TRANSCRIPT != 0) add("A transcrição parece diferir do que foi falado na gravação.")
        if (bitmask and WARN_NOISY != 0) add("Ruído de fundo constante detectado na gravação.")
        if (bitmask and WARN_PHONE != 0) add("Qualidade de chamada telefônica detectada na gravação.")
        if (bitmask and WARN_ECHO != 0) add("Eco acentuado detectado na gravação.")
    }

    @Synchronized
    fun rename(context: Context, id: String, name: String) {
        val atualizadas = list(context).map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }) else it }
        salvarIndiceNeuTts(context, atualizadas)
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        if (!isCustom(id)) return
        File(dir(context), "$id.mtv").delete()
        salvarIndiceNeuTts(context, list(context).filterNot { it.id == id })
    }
}

private fun salvarIndiceNeuTts(context: Context, voices: List<NeuTtsCustomVoices.Voice>) {
    val json = JSONArray()
    voices.forEach {
        json.put(
            JSONObject()
                .put("id", it.id)
                .put("name", it.name)
                .put("transcript", it.transcript)
                .put("languageTag", it.languageTag)
                .put("created", it.createdAt)
        )
    }
    NeuTtsCustomVoices.dir(context).mkdirs()
    File(NeuTtsCustomVoices.dir(context), "index.json").writeText(json.toString(), Charsets.UTF_8)
}
