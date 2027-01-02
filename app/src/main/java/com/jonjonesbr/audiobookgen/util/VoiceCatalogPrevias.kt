package com.jonjonesbr.audiobookgen.util

import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.KokoroModelManager
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PiperVitsModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes
import com.jonjonesbr.audiobookgen.tts.ZonosVozes

/** Clipes embarcados, URLs remotas e frases de exemplo usadas nas prévias de voz (▶). */
internal object VoiceCatalogPrevias {
    const val IDIOMA_PREVIA_SUPERTONIC = "pt"
    private const val ID_VOZ_MMS_PT = "mms-por::main-pt"

    private const val PREVIEW_TEXT_PT = "Olá! Esta é uma prévia da voz selecionada para a leitura do seu livro."
    private const val PREVIEW_TEXT_EN = "Hello! This is a preview of the selected voice for reading your book."
    private const val PREVIEW_TEXT_ES = "¡Hola! Esta es una vista previa de la voz seleccionada para leer tu libro."
    private const val PREVIEW_TEXT_FR = "Bonjour ! Voici un aperçu de la voix choisie pour la lecture de votre livre."
    private const val PREVIEW_TEXT_DE = "Hallo! Dies ist eine Vorschau der gewählten Stimme zum Vorlesen Ihres Buches."
    private const val PREVIEW_TEXT_IT = "Ciao! Questa è un'anteprima della voce scelta per la lettura del tuo libro."
    private const val PREVIEW_TEXT_KO = "안녕하세요! 선택한 목소리로 책을 읽어드리는 미리듣기입니다."

    private val regexVozSupertonic = Regex("supertonic-[fm][1-5](-pt)?")
    private val regexVozSupertonicV3 = Regex("supertonic-v3-[fm][1-5](-pt)?")
    private val estilosSupertonicMultilingues = setOf("f1", "m1")
    private val idiomasPreviaSupertonic = setOf("pt", "es", "en")

    fun previewClipUrl(vozId: String, idioma: String = IDIOMA_PREVIA_SUPERTONIC): String? {
        val remota = regexVozSupertonic.matches(vozId) ||
            ParadeeVozes.ehParadee(vozId) ||
            vozId == ID_VOZ_MMS_PT
        val nomeArquivo = if (remota) previewAssetName(vozId, idioma) else null
        return nomeArquivo?.let { "${KokoroModelManager.BASE_URL}/$it" }
    }

    fun previewAssetName(vozId: String, idioma: String = IDIOMA_PREVIA_SUPERTONIC): String? {
        val pacote = vozId.substringBefore("::", missingDelimiterValue = "")
        val ehPiper = pacote.isNotEmpty() && PiperVitsModelManager.models.any { it.id == pacote }
        return when {
            regexVozSupertonicV3.matches(vozId) -> {
                val estilo = vozId.removePrefix("supertonic-v3-").removeSuffix("-pt")
                "supertonic-v3-preview-$estilo-${idiomaPreviaSupertonic(vozId, idioma)}.mp3"
            }
            regexVozSupertonic.matches(vozId) -> {
                val estilo = vozId.removePrefix("supertonic-").removeSuffix("-pt")
                "supertonic-preview-$estilo-${idiomaPreviaSupertonic(vozId, idioma)}.mp3"
            }
            ParadeeVozes.ehParadee(vozId) -> "kokoro-preview-${vozId.removePrefix("kokoro-")}.mp3"
            TinyVocaVozes.ehTinyVoca(vozId) -> "tinyvoca-preview-${vozId.removePrefix("tinyvoca-")}.mp3"
            KittenVozes.ehKitten(vozId) -> "kitten-preview-${vozId.removePrefix("kitten-")}.mp3"
            ZonosVozes.ehZonos(vozId) -> "zonos-preview-${vozId.removePrefix("zonos3-")}.mp3"
            PokkaVozes.ehPokka(vozId) -> "pokka-preview-${vozId.removePrefix("pokka-")}.mp3"
            vozId == ID_VOZ_MMS_PT -> "mms-preview-main-pt.mp3"
            ehPiper -> "piper-preview-$pacote.mp3"
            else -> null
        }
    }

    fun usarClipeEmbarcadoPrimeiro(vozId: String, pacotePronto: Boolean): Boolean = when {
        previewAssetName(vozId) == null -> false
        vozId.startsWith("kokoro-") || vozId.startsWith("mms-por::") -> true
        else -> !pacotePronto
    }

    fun idiomaPreviaSupertonic(vozId: String, idioma: String): String {
        val multilingue = !vozId.endsWith("-pt") &&
            vozId.removePrefix("supertonic-v3-").removePrefix("supertonic-") in estilosSupertonicMultilingues
        val codigo = idioma.lowercase().substringBefore('-').substringBefore('_')
        return if (multilingue && codigo in idiomasPreviaSupertonic) codigo else IDIOMA_PREVIA_SUPERTONIC
    }

    fun previewSampleText(voice: VoiceOption): String = when {
        voice.language.startsWith("pt") -> PREVIEW_TEXT_PT
        voice.language.startsWith("es") -> PREVIEW_TEXT_ES
        voice.language.startsWith("fr") -> PREVIEW_TEXT_FR
        voice.language.startsWith("de") -> PREVIEW_TEXT_DE
        voice.language.startsWith("it") -> PREVIEW_TEXT_IT
        voice.language.startsWith("ko") -> PREVIEW_TEXT_KO
        voice.language.startsWith("en") -> PREVIEW_TEXT_EN
        else -> PREVIEW_TEXT_PT
    }
}
