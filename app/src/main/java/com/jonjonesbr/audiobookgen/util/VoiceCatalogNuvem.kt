package com.jonjonesbr.audiobookgen.util

import com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine
import com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine

/** Catálogos fixos dos motores em nuvem (sem download local). */
internal object VoiceCatalogNuvem {

    /** As 13 primeiras vozes Gemini da lista são femininas (as demais, masculinas). */
    private const val GEMINI_VOZES_FEMININAS = 13

    // IDs removidos pela Microsoft do catálogo público do Edge (fallback silencioso ou close code 1007).
    private val vozesEdgeMigradas = mapOf(
        "pt-BR-ThalitaMultilingualNeural" to "pt-BR-FranciscaNeural",
        "pt-PT-FernandaNeural" to "pt-PT-RaquelNeural",
        "es-MX-DaliaMultilingualNeural" to "es-MX-DaliaNeural",
        "es-MX-JorgeMultilingualNeural" to "es-MX-JorgeNeural",
        "fr-FR-VivienneMultilingualNeural" to "fr-FR-YvetteNeural",
        "fr-FR-RemyMultilingualNeural" to "fr-FR-YvesNeural",
        "de-DE-SeraphinaMultilingualNeural" to "de-DE-TanjaNeural",
        "de-DE-FlorianMultilingualNeural" to "de-DE-ChristophNeural",
        "it-IT-GiuseppeMultilingualNeural" to "it-IT-DiegoNeural"
    )

    fun migrarVozEdgeRemovida(voiceId: String): String = vozesEdgeMigradas[voiceId] ?: voiceId

    val edgeVoices = listOf(
        VoiceOption("pt-BR-FranciscaNeural", "Francisca", "pt-BR", false, "edge"),
        VoiceOption("pt-BR-AntonioNeural", "Antonio", "pt-BR", true, "edge"),
        VoiceOption("pt-PT-RaquelNeural", "Raquel", "pt-PT", false, "edge"),
        VoiceOption("en-US-AvaMultilingualNeural", "Ava", "en-US", false, "edge"),
        VoiceOption("en-US-AndrewMultilingualNeural", "Andrew", "en-US", true, "edge"),
        VoiceOption("en-US-EmmaMultilingualNeural", "Emma", "en-US", false, "edge"),
        VoiceOption("en-US-BrianMultilingualNeural", "Brian", "en-US", true, "edge"),
        VoiceOption("en-AU-WilliamMultilingualNeural", "William", "en-AU", true, "edge"),
        VoiceOption("fr-FR-YvetteNeural", "Yvette", "fr-FR", false, "edge"),
        VoiceOption("fr-FR-YvesNeural", "Yves", "fr-FR", true, "edge"),
        VoiceOption("de-DE-TanjaNeural", "Tanja", "de-DE", false, "edge"),
        VoiceOption("de-DE-ChristophNeural", "Christoph", "de-DE", true, "edge"),
        VoiceOption("it-IT-DiegoNeural", "Diego", "it-IT", true, "edge"),
        VoiceOption("ko-KR-HyunsuMultilingualNeural", "Hyunsu", "ko-KR", true, "edge")
    )

    val geminiVoices = listOf(
        "Aoede" to "Conversacional", "Kore" to "Energética", "Leda" to "Profissional",
        "Zephyr" to "Brilhante", "Achird" to "Especializada", "Algenib" to "Confiante",
        "Callirrhoe" to "Profissional", "Despina" to "Acolhedora", "Erinome" to "Articulada",
        "Laomedeia" to "Inquisitiva", "Pulcherrima" to "Animada", "Sulafat" to "Persuasiva",
        "Vindemiatrix" to "Calma", "Puck" to "Animado", "Charon" to "Suave", "Orus" to "Maduro",
        "Autonoe" to "Ressonante", "Iapetus" to "Claro", "Umbriel" to "Suave",
        "Achernar" to "Amigável", "Alnilam" to "Energético", "Enceladus" to "Entusiasta",
        "Fenrir" to "Natural", "Gacrux" to "Confiante", "Rasalgethi" to "Conversacional",
        "Sadachbia" to "Grave", "Sadaltager" to "Entusiasta", "Schedar" to "Casual",
        "Zubenelgenubi" to "Poderoso"
    ).mapIndexed { index, (name, _) ->
        VoiceOption(name, name, "multilingual", index >= GEMINI_VOZES_FEMININAS, "gemini")
    }

    val elevenLabsVoices = listOf(
        Triple("21m00Tcm4TlvDq8ikWAM", "Rachel", false) to "Calma, narração",
        Triple("pNInz6obpgDQGcFmaJgB", "Adam", true) to "Grave, narração",
        Triple("EXAVITQu4vr4xnSDxMaL", "Sarah", false) to "Suave",
        Triple("ErXwobaYiN019PkySvjV", "Antoni", true) to "Narração",
        Triple("MF3mGyEYCl7XYWbV9V6O", "Elli", false) to "Emotiva",
        Triple("TxGEqnHWrfWFTfGW9XjX", "Josh", true) to "Grave, narração",
        Triple("onwK4e9ZLuTAKqWW03F9", "Daniel", true) to "Autoritativa",
        Triple("ThT5KcBeYPX3keUQqHPh", "Dorothy", false) to "Agradável",
        Triple("XB0fDUnXU5powFXDhCwa", "Charlotte", false) to "Envolvente",
        Triple("N2lVS1w4EtoT3dr4eOWO", "Callum", true) to "Intensa"
    ).map { (info, desc) ->
        val (id, nome, masculina) = info
        VoiceOption("elevenlabs-$id", nome, "multilingual", masculina, "elevenlabs", description = desc)
    }

    val openAiDefaultVoices = listOf(
        Triple("alloy", "Alloy", false),
        Triple("ash", "Ash", true),
        Triple("ballad", "Ballad", true),
        Triple("coral", "Coral", false),
        Triple("echo", "Echo", true),
        Triple("fable", "Fable", false),
        Triple("nova", "Nova", false),
        Triple("onyx", "Onyx", true),
        Triple("sage", "Sage", false),
        Triple("shimmer", "Shimmer", false),
        Triple("verse", "Verse", true)
    ).map { (id, nome, masculina) ->
        VoiceOption(
            "${OpenAiCompatibleTtsEngine.PREFIXO_VOZ}$id",
            nome,
            "multilingual",
            masculina,
            "openai"
        )
    }

    @Volatile
    private var openAiCustomVoices: List<VoiceOption> = emptyList()

    fun atualizarVozesOpenAi(raw: String) {
        val nomes = OpenAiCompatibleTtsEngine.parseVozesPersonalizadas(raw)
        openAiCustomVoices = nomes.map { nome ->
            VoiceOption(
                id = "${OpenAiCompatibleTtsEngine.PREFIXO_VOZ}$nome",
                name = nome,
                language = "multilingual",
                isMale = false,
                engine = "openai",
                generoConhecido = false
            )
        }
    }

    fun openAiVoices(): List<VoiceOption> = openAiCustomVoices.ifEmpty { openAiDefaultVoices }

    val azureVoices = listOf(
        // Português (Brasil)
        Triple("pt-BR-FranciscaNeural", "Francisca", false) to "pt-BR",
        Triple("pt-BR-AntonioNeural", "Antonio", true) to "pt-BR",
        Triple("pt-BR-ThalitaMultilingualNeural", "Thalita (Multilíngue)", false) to "pt-BR",
        Triple("pt-BR-FabioNeural", "Fabio", true) to "pt-BR",
        Triple("pt-BR-GiovannaNeural", "Giovanna", false) to "pt-BR",
        Triple("pt-BR-BrendaNeural", "Brenda", false) to "pt-BR",
        Triple("pt-BR-DonatoNeural", "Donato", true) to "pt-BR",
        Triple("pt-BR-ValerioNeural", "Valerio", true) to "pt-BR",
        // Português (Portugal)
        Triple("pt-PT-RaquelNeural", "Raquel", false) to "pt-PT",
        Triple("pt-PT-DuarteNeural", "Duarte", true) to "pt-PT",
        // Inglês (EUA / Reino Unido)
        Triple("en-US-AvaMultilingualNeural", "Ava (Multilingual)", false) to "en-US",
        Triple("en-US-AndrewMultilingualNeural", "Andrew (Multilingual)", true) to "en-US",
        Triple("en-US-JennyNeural", "Jenny", false) to "en-US",
        Triple("en-US-GuyNeural", "Guy", true) to "en-US",
        Triple("en-GB-SoniaNeural", "Sonia", false) to "en-GB",
        Triple("en-GB-RyanNeural", "Ryan", true) to "en-GB",
        // Espanhol (Espanha / México)
        Triple("es-ES-ElviraNeural", "Elvira", false) to "es-ES",
        Triple("es-ES-AlvaroNeural", "Alvaro", true) to "es-ES",
        Triple("es-MX-DaliaNeural", "Dalia", false) to "es-MX",
        Triple("es-MX-JorgeNeural", "Jorge", true) to "es-MX"
    ).map { (info, idioma) ->
        val (id, nome, masculina) = info
        VoiceOption("${AzureSpeechTtsEngine.PREFIXO_VOZ}$id", nome, idioma, masculina, "azure")
    }

    fun find(id: String): VoiceOption? =
        edgeVoices.firstOrNull { it.id == id }
            ?: geminiVoices.firstOrNull { it.id == id }
            ?: elevenLabsVoices.firstOrNull { it.id == id }
            ?: openAiVoices().firstOrNull { it.id == id }
            ?: openAiDefaultVoices.firstOrNull { it.id == id }
            ?: azureVoices.firstOrNull { it.id == id }
}
