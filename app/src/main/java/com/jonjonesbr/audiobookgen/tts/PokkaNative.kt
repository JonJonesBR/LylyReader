package com.jonjonesbr.audiobookgen.tts

import android.system.Os
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import java.io.File

/**
 * Wrapper JNA da `libpokka_ffi.so` (Pokka, em Rust, na CPU). Um modelo aberto por vez: a carga é a parte lenta.
 *
 * Cada chamada bloqueia: chamar fora da thread principal e de uma thread por vez.
 *
 * @param pasta pasta do pacote (config.json, model.safetensors, tokenizer e assets de inglês).
 */
internal class PokkaNative(pasta: String) : PokkaModelo {
    private var motor: Pointer? = criarMotor(pasta)

    /**
     * Fala [texto] com a voz [voz] (vetor de 32 valores por quadro) e devolve o áudio mono de 24 kHz em floats.
     * Texto e voz chegam inteiros: o motor parte os textos longos e iguala o volume sozinho.
     */
    fun synthesize(texto: String, idioma: String, variedade: String?, voz: FloatArray): FloatArray {
        val ponteiro = motor ?: error("PokkaNative está fechado")
        val ok = lib.pokka_falar(ponteiro, texto, idioma, variedade, voz, voz.size.toLong(), SEMENTE)
        if (ok.toInt() == 0) throw IllegalStateException(lib.pokka_erro() ?: "falha desconhecida no Pokka")
        val quantidade = LongByReference()
        // O ponteiro do áudio só vale até a próxima fala: copiamos e liberamos o buffer nativo logo depois.
        return try {
            val audio = lib.pokka_audio(ponteiro, quantidade)
            if (audio != null) audio.getFloatArray(0, quantidade.value.toInt()) else FloatArray(0)
        } finally {
            lib.pokka_liberar_audio(ponteiro)
        }
    }

    /**
     * Sintetiza e grava o WAV mono diretamente do buffer nativo em blocos, evitando alocar o
     * FloatArray completo na heap da JVM. Devolve `false` se o motor não gerou áudio.
     */
    override fun sintetizarParaWav(
        texto: String,
        idioma: String,
        variedade: String?,
        voz: FloatArray,
        destino: File,
    ): Boolean {
        val ponteiro = motor ?: error("PokkaNative está fechado")
        val ok = lib.pokka_falar(ponteiro, texto, idioma, variedade, voz, voz.size.toLong(), SEMENTE)
        if (ok.toInt() == 0) throw IllegalStateException(lib.pokka_erro() ?: "falha desconhecida no Pokka")
        val quantidade = LongByReference()
        return try {
            val audio = lib.pokka_audio(ponteiro, quantidade)
            val total = quantidade.value.toInt()
            if (audio != null && total > 0) {
                escreverWav16BitMonoEmBlocos(total, PokkaVozes.SAMPLE_RATE, destino) { bloco, offset, n ->
                    audio.read(offset.toLong() * Float.SIZE_BYTES, bloco, 0, n)
                }
                true
            } else {
                false
            }
        } finally {
            lib.pokka_liberar_audio(ponteiro)
        }
    }

    override fun close() {
        motor?.let { lib.pokka_fechar(it) }
        motor = null
    }

    @Suppress("FunctionName")
    internal interface Lib : Library {
        fun pokka_abrir(pasta: String): Pointer?
        @Suppress("LongParameterList") // a assinatura é a da ponte em Rust
        fun pokka_falar(
            motor: Pointer,
            texto: String,
            idioma: String,
            variedade: String?,
            voz: FloatArray,
            valores: Long,
            semente: Long,
        ): Byte
        fun pokka_audio(motor: Pointer, quantidade: LongByReference): Pointer?
        fun pokka_liberar_audio(motor: Pointer)
        fun pokka_erro(): String?
        fun pokka_fechar(motor: Pointer)
    }

    private companion object {
        const val SEMENTE = 1L
        const val THREADS_MIN = 2
        const val THREADS_MAX = 4
        val lib: Lib = Native.load(
            "pokka_ffi",
            Lib::class.java,
            mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"),
        )

        /** Carrega o modelo. O Rayon lê a variável na primeira chamada, então ela vai antes de pokka_abrir. */
        fun criarMotor(pasta: String): Pointer {
            // Mesmo ajuste do Phonon: entre 2 e 4 threads.
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(THREADS_MIN, THREADS_MAX)
            Os.setenv("RAYON_NUM_THREADS", threads.toString(), true)
            // pokka_erro vale por thread: lido logo depois da falha, na mesma thread.
            val motor = lib.pokka_abrir(pasta)
            return motor ?: throw IllegalStateException(lib.pokka_erro() ?: "Pokka não abriu os pesos")
        }
    }
}
