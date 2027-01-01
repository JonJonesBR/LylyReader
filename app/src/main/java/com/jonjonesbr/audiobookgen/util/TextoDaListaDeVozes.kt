package com.jonjonesbr.audiobookgen.util

import java.text.Normalizer
import java.util.Locale

/**
 * Textos e busca da lista de vozes (folha "Selecionar voz"), em funções puras para testar sem o Android.
 * Cada voz ocupa duas linhas: o nome na primeira; motor, gênero e conexão na segunda.
 */
object TextoDaListaDeVozes {

    /** Nome que termina em "(…)": grupo 1 é o nome, grupo 2 o que está entre parênteses. */
    private val PARENTESES_FINAIS = Regex("^(.*\\S)\\s+\\(([^()]*)\\)$")
    private val MARCAS_DIACRITICAS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val ESPACOS = Regex("\\s+")

    /**
     * Tira o motor entre parênteses do nome, quando ele já aparece na linha de detalhe:
     * "Jeff (Piper media)" com motor "Piper" vira "Jeff". Um nome cujo parêntese não é o motor
     * ("Português (MMS)" com motor "Kokoro") fica como está. Motor em branco também não mexe no nome.
     */
    fun nomeSemMotor(nome: String, motor: String): String {
        val casamento = PARENTESES_FINAIS.find(nome)
        val dentroDosParenteses = casamento?.groupValues?.get(2).orEmpty()
        val tirarMotor = motor.isNotBlank() && casamento != null &&
            dentroDosParenteses.startsWith(motor, ignoreCase = true)
        return if (tirarMotor && casamento != null) casamento.groupValues[1] else nome
    }

    /** Número de cada item dentro do próprio idioma, na ordem da lista: [pt-BR, en-US, pt-BR] vira [1, 1, 2]. */
    fun numeroPorIdioma(idiomas: List<String>): List<Int> {
        val contagem = mutableMapOf<String, Int>()
        return idiomas.map { idioma ->
            val numero = (contagem[idioma] ?: 0) + 1
            contagem[idioma] = numero
            numero
        }
    }

    /** Junta as partes que existem (nulas ou em branco saem) com " · ". */
    fun linhaDeDetalhe(vararg partes: String?): String =
        partes.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")

    /** Remove acentos e normaliza para minúsculas para busca tolerante. */
    fun normalizarBusca(texto: String): String =
        MARCAS_DIACRITICAS.replace(Normalizer.normalize(texto, Normalizer.Form.NFD), "")
            .lowercase(Locale.ROOT)
            .trim()

    /**
     * Verifica se todos os termos de [consulta] (separados por espaço, sem acento) aparecem
     * em pelo menos um dos [campos] informados (ex.: "juliana pico", "antonio edge").
     */
    fun correspondeBusca(consulta: String, vararg campos: String?): Boolean {
        val normalizada = normalizarBusca(consulta)
        if (normalizada.isEmpty()) return true
        val termos = normalizada.split(ESPACOS).filter { it.isNotEmpty() }
        val camposNormalizados = campos.mapNotNull { it?.takeIf(String::isNotBlank)?.let(::normalizarBusca) }
        return termos.all { termo -> camposNormalizados.any { campo -> campo.contains(termo) } }
    }

    /** Rótulo do motor mostrado na linha de detalhe e usado na busca; null para vozes do Android. */
    @Suppress("CyclomaticComplexMethod")
    fun rotuloDoMotor(voice: VoiceOption, rotuloImportada: String): String? = when (voice.engine) {
        "edge" -> "Edge"
        "gemini" -> "Gemini"
        "elevenlabs" -> "ElevenLabs"
        "openai" -> "OpenAI"
        "azure" -> "Azure Speech"
        "onnx" -> if (voice.id.startsWith("supertonic-v3-")) "Supertonic 3" else "Supertonic 2"
        "pocket" -> "Pocket"
        "phonon" -> if (com.jonjonesbr.audiobookgen.tts.PhononVozes.ehPacotePt(voice.id)) "Phonon PT" else "Phonon"
        "moss" -> "MOSS Nano"
        "neutts" -> "NeuTTS Mini 1"
        "zonos" -> "ZONOS3-Mini"
        "pokka" -> if (com.jonjonesbr.audiobookgen.tts.PokkaVozes.eh421M(voice.id)) "Pokka 421M" else "Pokka Mini"
        "kokoro" -> rotuloMotorKokoro(voice.id, rotuloImportada)
        else -> null
    }

    private fun rotuloMotorKokoro(voiceId: String, rotuloImportada: String): String {
        val pacote = voiceId.substringBefore("::")
        val kitten = com.jonjonesbr.audiobookgen.tts.KittenVozes.spec(voiceId)
        val tinyVoca = com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.spec(voiceId)
        return when {
            pacote == "mms-por" -> "MMS"
            com.jonjonesbr.audiobookgen.tts.PiperVitsModelManager.models.any { it.id == pacote } -> "Piper"
            com.jonjonesbr.audiobookgen.tts.ParadeeVozes.ehParadee(voiceId) -> "Paradee"
            tinyVoca != null -> if (tinyVoca.pacoteId == com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.PACOTE_HAPLE) {
                "Tiny-Voca Haple"
            } else {
                "Tiny-Voca SemFence"
            }
            kitten != null -> "Kitten ${kitten.familia}"
            voiceId.startsWith("kokoro-") -> "Kokoro"
            else -> rotuloImportada
        }
    }
}
