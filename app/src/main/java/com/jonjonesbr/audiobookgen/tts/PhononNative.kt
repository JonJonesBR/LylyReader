package com.jonjonesbr.audiobookgen.tts

import android.system.Os
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * Wrapper JNA da `libptts_ffi.so` (Phonon, na CPU), adaptado de `android/PhononTTS.kt` do repositório ptts.
 * Um modelo carregado: a carga é a parte lenta, então fica aberto enquanto o serviço o usa; [close] libera.
 *
 * Cada chamada bloqueia: chamar fora da thread principal e de uma thread por vez.
 *
 * @param modelDir pasta de checkpoint (config.json, tokenizer.json, pesos e vozes).
 * @param lang normalização do texto: "pt", "en", "es" ou "none".
 */
internal class PhononNative(modelDir: String, lang: String) : PhononModelo {
    private var handle: Pointer? = criarModelo(modelDir, lang)

    private var onAudio: (FloatArray, Int) -> Boolean = { _, _ -> true }
    private var frameBuf = FloatArray(0)

    // O que onAudio lançou. O JNA registraria a exceção e devolveria `false` ao código nativo, que lê como
    // "parar"; então guardamos, paramos e relançamos em speak().
    private var thrown: Throwable? = null

    // Campo, e não variável local, para o callback viver enquanto o código nativo o usa.
    private val onFrame = Lib.FrameFn { pcm, n, _ ->
        try {
            val count = n.toInt()
            if (count <= 0) {
                true
            } else {
                if (frameBuf.size < count) frameBuf = FloatArray(count)
                pcm.read(0, frameBuf, 0, count)
                onAudio(frameBuf, count)
            }
        } catch (@Suppress("TooGenericExceptionCaught") t: Throwable) {
            thrown = t
            false
        }
    }

    /** Vozes que este checkpoint traz, ordenadas. */
    val voices: List<String>
        get() = names(lib.ptts_voices(handleAberto))

    /** Idiomas para os quais o modelo foi treinado. */
    val languages: List<String>
        get() = names(lib.ptts_languages(handleAberto))

    private fun names(block: Pointer): List<String> {
        val names = mutableListOf<String>()
        var offset = 0L
        while (true) {
            val name = block.getString(offset, "UTF-8")
            if (name.isEmpty()) return names
            names += name
            offset += name.toByteArray(Charsets.UTF_8).size + 1
        }
    }

    /** Fala com a voz [name] (um de [voices]) a partir de agora. */
    override fun setVoice(name: String) = check(lib.ptts_set_voice(handleAberto, name))

    /** Normaliza o texto como [lang] a partir da próxima síntese, sem recarregar o modelo. */
    override fun setLanguage(lang: String) = check(lib.ptts_set_language(handleAberto, lang))

    /**
     * Amostragem com [temperature] a partir de agora: valor maior varia mais, 0 tira a aleatoriedade.
     * O padrão é o do modelo. Lança para temperatura negativa ou infinita.
     */
    fun setTemperature(temperature: Float) = check(lib.ptts_set_temperature(handleAberto, temperature))

    /** Semente da amostragem a partir de agora, até ser trocada: a mesma semente dá o mesmo áudio. */
    override fun setSeed(seed: Long) = lib.ptts_set_seed(handleAberto, seed)

    override fun sintetizar(text: String, onAudio: (FloatArray, Int) -> Boolean) {
        speak(text, onAudio)
    }

    /**
     * Fala [text], entregando a [onAudio] cada pedaço de áudio assim que é gerado: floats mono de 24 kHz
     * em [-1, 1]. Devolver false em [onAudio] para parar cedo. Retorna quando todo o áudio foi entregue,
     * com os tempos da fala. O que [onAudio] lançar, [speak] relança. [onAudio] não pode chamar este objeto.
     */
    fun speak(text: String, onAudio: (FloatArray, Int) -> Boolean): Result {
        this.onAudio = onAudio
        thrown = null
        val out = Result()
        val ok = lib.ptts_speak(handleAberto, text, onFrame, null, out)
        thrown?.let {
            thrown = null
            throw it
        }
        check(ok)
        return out
    }

    override fun close() {
        handle?.let { lib.ptts_free(it) }
        handle = null
    }

    private val handleAberto: Pointer
        get() = handle ?: error("PhononNative está fechado")

    private fun check(ok: Byte) {
        if (ok.toInt() == 0) throw IllegalStateException(lib.ptts_last_error(handle))
    }

    /** Carrega o modelo. O runtime lê a variável de ambiente na primeira chamada, antes de ptts_new. */
    private fun criarModelo(modelDir: String, lang: String): Pointer {
        // Calibrado entre 2 e 4 threads: aproveita núcleos rápidos sem saturar núcleos pequenos.
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, THREADS_MAX)
        Os.setenv("RAYON_NUM_THREADS", threads.toString(), true)
        return lib.ptts_new(modelDir, 0, lang) ?: throw IllegalStateException(lib.ptts_last_error(null))
    }

    /** Os tempos de uma fala: `PttsResult` em ptts.h; o `size_t` vira `Long` em 64 bits. */
    @Structure.FieldOrder("frames", "samples", "ttfaMs", "totalMs")
    class Result : Structure() {
        @JvmField var frames: Int = 0
        @JvmField var samples: Long = 0
        @JvmField var ttfaMs: Double = 0.0
        @JvmField var totalMs: Double = 0.0
    }

    /** ptts.h. O `bool` de C é um byte, que o `Boolean` do JNA (quatro bytes) leria errado. */
    @Suppress("FunctionName")
    private interface Lib : Library {
        fun ptts_new(dir: String, unit: Int, lang: String): Pointer?
        fun ptts_speak(h: Pointer, text: String, cb: FrameFn, user: Pointer?, out: Result): Byte
        fun ptts_voices(h: Pointer): Pointer
        fun ptts_set_voice(h: Pointer, name: String): Byte
        fun ptts_set_language(h: Pointer, lang: String): Byte
        fun ptts_languages(h: Pointer): Pointer
        fun ptts_set_temperature(h: Pointer, temperature: Float): Byte
        fun ptts_set_seed(h: Pointer, seed: Long)
        fun ptts_last_error(h: Pointer?): String?
        fun ptts_free(h: Pointer)

        /** `PttsFrameFn`. `n` é um `size_t`, de 64 bits nas duas ABIs geradas pelo build.sh. */
        fun interface FrameFn : Callback {
            fun invoke(pcm: Pointer, n: Long, user: Pointer?): Boolean
        }
    }

    private companion object {
        const val THREADS_MIN = 2
        const val THREADS_MAX = 4
        val lib: Lib = Native.load("ptts_ffi", Lib::class.java)
    }
}
