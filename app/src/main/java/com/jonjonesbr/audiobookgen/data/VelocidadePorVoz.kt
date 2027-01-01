package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes

/**
 * Velocidade padrão da leitura guiada para cada família de vozes, nos valores que soaram melhor no uso.
 * Várias famílias dividem o motor "kokoro" (Piper, Paradee, Tiny-Voca, Kitten), por isso a família sai do
 * id da voz, e não só do motor. A velocidade que o usuário ajusta fica lembrada por família (ver [AppPrefs]).
 */
object VelocidadePorVoz {
    const val SUPERTONIC = "supertonic"
    const val PARADEE = "paradee"
    const val TINYVOCA_HAPLE = "tinyvoca-haple"
    const val TINYVOCA_SEMFENCE = "tinyvoca-semfence"
    const val KITTEN_PICO = "kitten-pico"
    const val KITTEN_NANO = "kitten-nano"
    const val PIPER = "piper"
    const val POCKET = "pocket"
    const val PHONON = "phonon"
    const val MOSS = "moss"
    const val ZONOS = "zonos"
    const val POKKA = "pokka"
    const val NEUTTS = "neutts"
    const val EDGE = "edge"

    private const val FAMILIA_NANO = "Nano"

    private const val MAIS_LENTA = 0.8f
    private const val LENTA = 0.85f
    private const val MEDIA = 0.9f
    private const val QUASE_NORMAL = 0.95f
    private const val NORMAL = 1.0f

    private val PADROES = mapOf(
        SUPERTONIC to QUASE_NORMAL,
        PARADEE to MEDIA,
        TINYVOCA_HAPLE to MEDIA,
        TINYVOCA_SEMFENCE to MEDIA,
        KITTEN_PICO to NORMAL,
        KITTEN_NANO to NORMAL,
        PIPER to MAIS_LENTA,
        POCKET to LENTA,
        PHONON to LENTA,
        MOSS to LENTA,
        ZONOS to NORMAL,
        POKKA to NORMAL,
        NEUTTS to NORMAL,
        EDGE to LENTA,
    )

    private val FAMILIA_POR_MOTOR = mapOf(
        POCKET to POCKET,
        PHONON to PHONON,
        MOSS to MOSS,
        ZONOS to ZONOS,
        POKKA to POKKA,
        NEUTTS to NEUTTS,
        EDGE to EDGE,
        "onnx" to SUPERTONIC,
    )

    private val FAMILIA_POR_PREFIXO = listOf(
        "pocket-" to POCKET,
        "moss-ptbr-" to MOSS,
        "zonos3-" to ZONOS,
        "pokka-" to POKKA,
        "neutts-" to NEUTTS,
        "supertonic-" to SUPERTONIC,
        "piper-" to PIPER,
    )

    /** Família da voz para a velocidade: as listadas acima, ou o próprio motor (Kokoro, Android, Gemini…). */
    fun familia(motor: String, voz: String?): String {
        val id = voz.orEmpty()
        return FAMILIA_POR_PREFIXO.firstOrNull { (prefixo, _) -> id.startsWith(prefixo) }?.second
            ?: FAMILIA_POR_MOTOR[motor]
            ?: familiaEspecial(id)
            ?: motor
    }

    private fun familiaEspecial(id: String): String? = when {
        PhononVozes.ehPhonon(id) -> PHONON
        ParadeeVozes.ehParadee(id) -> PARADEE
        else -> familiaDoPacote(id)
    }

    private fun familiaDoPacote(id: String): String? = when {
        TinyVocaVozes.pacoteDaVoz(id) == TinyVocaVozes.PACOTE_HAPLE -> TINYVOCA_HAPLE
        TinyVocaVozes.pacoteDaVoz(id) == TinyVocaVozes.PACOTE_SEMFENCE -> TINYVOCA_SEMFENCE
        KittenVozes.ehKitten(id) -> if (KittenVozes.spec(id)?.familia == FAMILIA_NANO) KITTEN_NANO else KITTEN_PICO
        else -> null
    }

    /** Padrão da [familia]; as que não estão na tabela ficam em [AppPrefs.GUIDED_SPEED_DEFAULT]. */
    fun padraoDaFamilia(familia: String): Float = PADROES[familia] ?: AppPrefs.GUIDED_SPEED_DEFAULT

    fun padrao(motor: String, voz: String?): Float = padraoDaFamilia(familia(motor, voz))
}
