package com.jonjonesbr.audiobookgen.tts

import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R

/** Vozes do pacote ZONOS3-Mini (português, inglês e espanhol). Os arquivos `.f32` ficam em `assets/zonos/`. */
internal object ZonosVozes {
    const val PACOTE_ID = "zonos3-mini"
    const val PREFIXO = "zonos3-"
    const val SAMPLE_RATE = 44_100

    // Muda a revisão do cache de áudio quando a voz ou o motor mudarem o som gerado.
    const val REVISAO_CACHE = "zonos3-mini-v1"
    const val LICENCA = "Apache-2.0"

    data class Spec(
        val voiceId: String,
        val nome: String,
        val locale: String,
        val feminina: Boolean,
        val estilo: String? = null,
    ) {
        /** Idioma do motor ("pt", "en" ou "es"): o locale antes do hífen. */
        val idioma: String get() = locale.substringBefore('-')

        /** Caminho do vetor de voz em `assets`: 192 floats little-endian. */
        val asset: String get() = "zonos/${voiceId.removePrefix(PREFIXO)}.f32"
    }

    val todas: List<Spec> = listOf(
        Spec("zonos3-pt-leonor", "Leonor", "pt-BR", true),
        Spec("zonos3-pt-cecilia", "Cecília", "pt-BR", true),
        Spec("zonos3-pt-elisa", "Elisa", "pt-BR", true),
        Spec("zonos3-pt-livia", "Lívia", "pt-BR", true),
        Spec("zonos3-pt-teresa", "Teresa", "pt-BR", true),
        Spec("zonos3-pt-thiago", "Thiago", "pt-BR", false),
        Spec("zonos3-pt-heitor", "Heitor", "pt-BR", false),
        Spec("zonos3-pt-augusto", "Augusto", "pt-BR", false),
        Spec("zonos3-pt-joaquim", "Joaquim", "pt-BR", false),
        Spec("zonos3-pt-murilo", "Murilo", "pt-BR", false),
        Spec("zonos3-en-savannah", "Savannah", "en-US", true),
        Spec("zonos3-en-imogen", "Imogen", "en-GB", true),
        Spec("zonos3-en-morgana", "Morgana", "en-US", true, "bruxa"),
        Spec("zonos3-en-sakura", "Sakura", "en-US", true, "anime"),
        Spec("zonos3-en-willow", "Willow", "en-US", true, "sussurro"),
        Spec("zonos3-en-wyatt", "Wyatt", "en-US", false),
        Spec("zonos3-en-rupert", "Rupert", "en-GB", false),
        Spec("zonos3-en-cillian", "Cillian", "en-IE", false),
        Spec("zonos3-en-jett", "Jett", "en-US", false, "enérgico"),
        Spec("zonos3-en-thaddeus", "Thaddeus", "en-US", false, "locutor"),
        Spec("zonos3-es-ximena", "Ximena", "es-ES", true),
        Spec("zonos3-es-rodrigo", "Rodrigo", "es-ES", false),
    )

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    fun ehZonos(voiceId: String): Boolean = voiceId.startsWith(PREFIXO)

    @StringRes
    fun rotuloEstilo(estilo: String?): Int? = when (estilo) {
        "bruxa" -> R.string.zonos_estilo_bruxa
        "anime" -> R.string.zonos_estilo_anime
        "sussurro" -> R.string.zonos_estilo_sussurro
        "enérgico" -> R.string.zonos_estilo_energico
        "locutor" -> R.string.zonos_estilo_locutor
        else -> null
    }
}
