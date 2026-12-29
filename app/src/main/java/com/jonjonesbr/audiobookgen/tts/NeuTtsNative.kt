package com.jonjonesbr.audiobookgen.tts

import android.system.Os
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * Wrapper JNA da `libneutts.so` (NeuTTS Mini 1 em CPU Android).
 * A telemetria é desativada em camada tripla: build (`NEUTTS_TELEMETRY_DEFAULT=-1`),
 * ambiente (`NEUTTS_TELEMETRY=0` e `DO_NOT_TRACK=1`) e opções (`options.telemetry = 0`).
 *
 * Cada chamada bloqueia: chamar fora da thread principal e sob trava (uma chamada por vez).
 */
internal class NeuTtsNative(
    backbonePath: String,
    decoderPath: String,
    dataDir: String?,
) : AutoCloseable {
    private var modelHandle: Pointer? = abrirModelo(backbonePath, decoderPath, dataDir)
    private var voiceHandle: Pointer? = null
    private var voiceKey: String? = null

    private var onAudio: (FloatArray, Int) -> Boolean = { _, _ -> true }
    private var onWord: (Int, String, Double, Double) -> Unit = { _, _, _, _ -> }
    private var frameBuf = FloatArray(0)
    private var thrown: Throwable? = null

    // Campos de instância mantêm os callbacks vivos no JNA durante toda a chamada nativa.
    private val audioCallback = Lib.AudioCallback { samples, nSamples, _ ->
        try {
            val count = nSamples.toInt()
            if (count <= 0) {
                1
            } else {
                if (frameBuf.size < count) frameBuf = FloatArray(count)
                samples.read(0, frameBuf, 0, count)
                if (onAudio(frameBuf, count)) 1 else 0
            }
        } catch (@Suppress("TooGenericExceptionCaught") t: Throwable) {
            thrown = t
            0
        }
    }

    private val wordCallback = Lib.WordCallback { index, textPtr, startS, endS, _ ->
        try {
            val palavra = textPtr?.getString(0, "UTF-8").orEmpty()
            if (palavra.isNotBlank()) onWord(index, palavra, startS, endS)
        } catch (@Suppress("TooGenericExceptionCaught") t: Throwable) {
            if (thrown == null) thrown = t
        }
    }

    /** Abre (ou reutiliza em cache) o perfil `.mtv` com sua transcrição e idioma (`pt`, `en`, `es`). */
    fun openVoice(voicePath: String, transcript: String, language: String) {
        val chave = "$voicePath|$language|$transcript"
        if (voiceHandle != null && voiceKey == chave) return
        fecharVozAtual()
        val out = PointerByReference()
        val status = lib.neutts_voice_open(modeloAberto(), voicePath, transcript, language, out)
        verificarStatus(status, "neutts_voice_open")
        voiceHandle = out.value ?: error("neutts_voice_open não retornou ponteiro de voz")
        voiceKey = chave
    }

    /**
     * Sintetiza [text] em streaming (24 kHz mono float em [-1, 1]), entregando o áudio e os
     * tempos exatos de cada palavra falada.
     */
    @Suppress("LongParameterList")
    fun synthesizeStream(
        text: String,
        language: String,
        seed: Long,
        onAudio: (FloatArray, Int) -> Boolean,
        onWord: (Int, String, Double, Double) -> Unit,
    ) {
        val voz = voiceHandle ?: error("Nenhuma voz NeuTTS aberta")
        this.onAudio = onAudio
        this.onWord = onWord
        thrown = null
        val streamOpts = StreamOptions().apply { sentences = 1 }
        val status = lib.neutts_synthesize_stream_ex(
            modeloAberto(),
            voz,
            text,
            language,
            seed,
            streamOpts,
            audioCallback,
            null,
            wordCallback,
            null,
            null,
        )
        thrown?.let { erro ->
            thrown = null
            throw erro
        }
        verificarStatus(status, "neutts_synthesize_stream_ex")
    }

    /** Cria um arquivo `.mtv` clonado a partir de PCM mono float [-1, 1] a [sampleRate] Hz. */
    @Suppress("LongParameterList")
    fun createVoice(
        encoderPath: String,
        samples: FloatArray,
        sampleRate: Int,
        transcript: String,
        language: String,
        outPath: String,
    ): Int {
        val warnings = IntByReference(0)
        val status = lib.neutts_voice_create_ex(
            modeloAberto(),
            encoderPath,
            samples,
            samples.size.toLong(),
            sampleRate,
            transcript,
            language,
            outPath,
            warnings,
        )
        verificarStatus(status, "neutts_voice_create_ex")
        return warnings.value
    }

    override fun close() {
        fecharVozAtual()
        modelHandle?.let { lib.neutts_model_close(it) }
        modelHandle = null
    }

    private fun modeloAberto(): Pointer = modelHandle ?: error("NeuTtsNative está fechado")

    private fun fecharVozAtual() {
        voiceHandle?.let { lib.neutts_voice_close(it) }
        voiceHandle = null
        voiceKey = null
    }

    private fun abrirModelo(backbonePath: String, decoderPath: String, dataDir: String?): Pointer {
        Os.setenv("NEUTTS_TELEMETRY", "0", true)
        Os.setenv("DO_NOT_TRACK", "1", true)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, THREADS_MAX)
        val opts = Options().apply {
            n_threads = threads
            data_dir = dataDir
            neural_engine = NEURAL_ENGINE_OFF
            telemetry = 0
        }
        val out = PointerByReference()
        val status = lib.neutts_model_open(backbonePath, decoderPath, opts, out)
        verificarStatus(status, "neutts_model_open")
        return out.value ?: error("neutts_model_open não retornou ponteiro de modelo")
    }

    private fun verificarStatus(status: Int, operacao: String) {
        if (status != STATUS_OK) {
            val detalhe = runCatching { lib.neutts_last_error() }.getOrNull().orEmpty()
            val sufixo = if (detalhe.isNotBlank()) ": $detalhe" else ""
            error("NeuTTS $operacao falhou (status=$status)$sufixo")
        }
    }

    @Suppress("VariableNaming")
    @Structure.FieldOrder("n_threads", "data_dir", "neural_engine", "telemetry", "reserved")
    class Options : Structure() {
        @JvmField var n_threads: Int = 0
        @JvmField var data_dir: String? = null
        @JvmField var neural_engine: Int = NEURAL_ENGINE_OFF
        @JvmField var telemetry: Int = 0
        @JvmField var reserved: IntArray = IntArray(OPTIONS_RESERVED_LEN)
    }

    @Structure.FieldOrder("sentences", "reserved")
    class StreamOptions : Structure() {
        @JvmField var sentences: Int = 1
        @JvmField var reserved: IntArray = IntArray(STREAM_OPTIONS_RESERVED_LEN)
    }

    @Suppress("FunctionName", "LongParameterList")
    private interface Lib : Library {
        fun neutts_last_error(): String?
        fun neutts_model_open(
            backbonePath: String,
            decoderPath: String,
            options: Options?,
            outModel: PointerByReference,
        ): Int

        fun neutts_model_close(model: Pointer)

        fun neutts_voice_open(
            model: Pointer,
            voicePath: String,
            transcript: String,
            language: String,
            outVoice: PointerByReference,
        ): Int

        fun neutts_voice_close(voice: Pointer)

        fun neutts_voice_create_ex(
            model: Pointer,
            encoderPath: String,
            samples: FloatArray,
            nSamples: Long,
            sampleRate: Int,
            transcript: String,
            language: String,
            outPath: String,
            outWarnings: IntByReference?,
        ): Int

        fun neutts_synthesize_stream_ex(
            model: Pointer,
            voice: Pointer,
            text: String,
            language: String,
            seed: Long,
            options: StreamOptions?,
            onAudio: AudioCallback,
            onSources: Pointer?,
            onWord: WordCallback?,
            user: Pointer?,
            outAudio: Pointer?,
        ): Int

        fun interface AudioCallback : Callback {
            fun invoke(samples: Pointer, nSamples: Long, user: Pointer?): Int
        }

        fun interface WordCallback : Callback {
            fun invoke(index: Int, text: Pointer?, startS: Double, endS: Double, user: Pointer?)
        }
    }

    private companion object {
        const val STATUS_OK = 0
        const val NEURAL_ENGINE_OFF = 2
        const val THREADS_MIN = 2
        const val THREADS_MAX = 4
        const val OPTIONS_RESERVED_LEN = 4
        const val STREAM_OPTIONS_RESERVED_LEN = 7
        val lib: Lib = Native.load("neutts", Lib::class.java)
    }
}
