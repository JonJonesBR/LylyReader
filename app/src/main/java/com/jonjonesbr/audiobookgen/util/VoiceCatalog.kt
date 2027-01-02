@file:Suppress("LargeClass")

package com.jonjonesbr.audiobookgen.util

import android.content.Context
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.PhononModelManager
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PokkaModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import java.util.Locale

/** Id da Santa inglesa do Kokoro (`am_santa`), que tem o mesmo nome da Santa pt-BR. */
private const val ID_SANTA_INGLES = "kokoro-en-am-santa"

data class VoiceOption(
    val id: String,
    val name: String,
    val language: String,
    val isMale: Boolean,
    val engine: String,
    /** Texto de ajuda exibido na tela de configurações */
    val description: String = "",
    /**
     * Voz-coringa de motores de terceiros (ex.: "NOT_SET" do MultiTTS) que delega a escolha
     * real de voz/idioma para dentro do próprio app do motor — não tem idioma/gênero reais pra
     * mostrar, então [displayLabel] não deve anexar esses sufixos nem o rótulo do motor.
     */
    val isGenerico: Boolean = false,
    /**
     * Voz do motor "android" cujo pacote de dados o próprio motor (ex.: Google TTS) ainda não
     * baixou no aparelho — sintetizar com ela falha até o usuário baixar pelas Configurações do
     * Android. Ver [com.jonjonesbr.audiobookgen.ui.VoiceDownloadFlow].
     */
    val precisaBaixarNoSistema: Boolean = false,
    /** False quando o gênero não está confirmado pela fonte do modelo. */
    val generoConhecido: Boolean = true,
    /** Voz do Android que o motor diz precisar de internet (Voice.isNetworkConnectionRequired). */
    val precisaInternet: Boolean = false,
    /** Qualidade que o motor Android informa (Voice.quality); 0 = não informada. Só vozes Android. */
    val qualidade: Int = 0
) {
    /**
     * Nome mostrado ao usuário. A Santa inglesa (`am_santa`) tem o mesmo nome da Santa pt-BR; por isso
     * recebe um rótulo que diz o idioma. O id e o sid não mudam.
     */
    fun nomeExibido(context: Context): String =
        if (id == ID_SANTA_INGLES) context.getString(R.string.voice_nome_santa_ingles) else name

    fun displayLabel(context: Context): String {
        if (isGenerico) return name
        return "${nomeExibido(context)} · ${metaLabel(context)}"
    }

    fun displayLabel(multilingualLabel: String, maleLabel: String, femaleLabel: String): String {
        if (isGenerico) return name
        return "$name · ${metaLabel(multilingualLabel, maleLabel, femaleLabel)}"
    }

    /**
     * Só a parte de idioma/gênero (sem o nome) — usada em listas que mostram nome e
     * metadados em linhas separadas (ex.: [VoiceBottomSheet]) para evitar uma única
     * linha longa e com quebra ruim.
     */
    fun metaLabel(context: Context): String =
        metaLabel(
            context.getString(R.string.voice_language_multilingual),
            context.getString(R.string.voice_gender_male),
            context.getString(R.string.voice_gender_female)
        )

    fun metaLabel(multilingualLabel: String, maleLabel: String, femaleLabel: String): String {
        val languageLabel =
            if (language == "multilingual") multilingualLabel
            else language
        if (!generoConhecido) return languageLabel
        val genderLabel = if (isMale) maleLabel else femaleLabel
        return "$languageLabel · $genderLabel"
    }
}

/**
 * UM pacote de download que habilita N vozes (V6 T2.1 — RN-3).
 *
 * A unidade de download é o PACOTE, nunca a voz individual — uma voz nunca é baixada sozinha.
 * Casos reais: Kokoro (1 bundle FP32 ~350MB → Dora/Alex/Santa), Supertonic (1 pacote V2 → 12+
 * vozes) e, no futuro, a Parte A (MMS-por: 1 bundle → 1+ vozes) e a Parte B (BYOM: arquivo
 * importado registra 1+ vozes). O estado de prontidão ([isPronto]) pertence ao pacote.
 */
/** Assinatura de progresso dos downloads de pacote (mesma do Supertonic/Kokoro). */
typealias ProgressoDownload = (nome: String, pct: Float, bytes: Long, total: Long) -> Unit

data class PacoteVozes(
    /** Raiz do modelo (o que o [VoiceCatalog.modelRootId] devolve) — ex.: "kokoro". */
    val id: String,
    /** Motor que sintetiza as vozes do pacote (ex.: "kokoro", "onnx"). */
    val engine: String,
    /** Nome amigável do pacote para UI. */
    val nomeExibicao: String,
    /** Tamanho ÚNICO do download do pacote em MB (não por voz). */
    val tamanhoDownloadMb: Int,
    /** Vozes habilitadas por este download. */
    val vozes: List<VoiceOption>,
    /** Prontidão do DOWNLOAD do pacote (não por voz). */
    val isPronto: (Context) -> Boolean,
    /** Bytes ocupados em disco quando baixado (0 = não baixado). */
    val tamanhoOcupadoBytes: (Context) -> Long = { 0L },
    /** Mecanismo de download do pacote (a UI mostra diálogo/progresso; aqui só o download).
     * Null = sem download (nuvem não entra na gestão offline). */
    val download: (suspend (Context, ProgressoDownload) -> Unit)? = null,
    /** Remove o pacote do disco (restaura o estado "não baixado"). */
    val delete: (Context) -> Unit = {},
    /**
     * Pacote que só aparece no catálogo (Central de downloads, card de Ajustes, seletor de
     * vozes) quando já estiver instalado. Quem já baixou continua vendo, usando e apagando.
     * Ver [VoiceCatalog.visivelParaDownload].
     */
    val ocultoSemInstalacao: Boolean = false,
    /**
     * Idiomas do pacote quando ele não lista vozes próprias (ex.: pacote de idioma do motor que só
     * cobre o idioma, sem voz no catálogo). Usado pelo filtro de idioma da Central de downloads.
     */
    val idiomas: List<String> = emptyList(),
    /**
     * Motivo (string res) pelo qual o pacote não fica pronto com um download agora — ex.: voz clonada
     * cujo codificador o usuário ainda não preparou. Null = baixar resolve.
     */
    val bloqueio: (Context) -> Int? = { null },
    /** O aparelho atende ao que o motor exige; se não, o pacote some das listas. */
    val compativel: () -> Boolean = { true }
)

/** Vozes separadas pela correspondência com o idioma atual do app. */
data class GruposVozesPorIdioma(
    val idiomaPreferido: String?,
    val recomendadas: List<VoiceOption>,
    val outras: List<VoiceOption>
)

// Registro de pacotes + consultas de catálogo cresceram de forma legítima com o modelo
// "1 download → N vozes" (T2.1/RN-3) e as APIs de runtime da Parte B — supressão pontual.
@Suppress("TooManyFunctions")
object VoiceCatalog {

    /** Supertonic distribui 5 estilos por gênero (F1–F5 e M1–M5). */
    private const val SUPERTONIC_STYLES_PER_GENDER = 5

    /** As 13 primeiras vozes Gemini da lista são femininas (as demais, masculinas). */
    private const val GEMINI_VOZES_FEMININAS = 13

    // ──────────────────────────────────────────────────────────────────────────
    //  Catálogos fixos (nuvem — não têm download)
    // ──────────────────────────────────────────────────────────────────────────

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

    /** Converte IDs Edge descontinuados pela Microsoft salvos em preferências para os equivalentes ativos. */
    fun migrarVozEdgeRemovida(voiceId: String): String = vozesEdgeMigradas[voiceId] ?: voiceId

    // Edge TTS (online, sem download)
    private val edgeVoices = listOf(
        VoiceOption("pt-BR-FranciscaNeural",           "Francisca", "pt-BR", false, "edge"),
        VoiceOption("pt-BR-AntonioNeural",             "Antonio",   "pt-BR", true,  "edge"),
        VoiceOption("pt-PT-RaquelNeural",              "Raquel",    "pt-PT", false, "edge"),
        VoiceOption("en-US-AvaMultilingualNeural",     "Ava",       "en-US", false, "edge"),
        VoiceOption("en-US-AndrewMultilingualNeural",  "Andrew",    "en-US", true,  "edge"),
        VoiceOption("en-US-EmmaMultilingualNeural",    "Emma",      "en-US", false, "edge"),
        VoiceOption("en-US-BrianMultilingualNeural",   "Brian",     "en-US", true,  "edge"),
        VoiceOption("en-AU-WilliamMultilingualNeural", "William",   "en-AU", true,  "edge"),
        VoiceOption("fr-FR-YvetteNeural",              "Yvette",    "fr-FR", false, "edge"),
        VoiceOption("fr-FR-YvesNeural",                "Yves",      "fr-FR", true,  "edge"),
        VoiceOption("de-DE-TanjaNeural",               "Tanja",     "de-DE", false, "edge"),
        VoiceOption("de-DE-ChristophNeural",           "Christoph", "de-DE", true,  "edge"),
        VoiceOption("it-IT-DiegoNeural",               "Diego",     "it-IT", true,  "edge"),
        VoiceOption("ko-KR-HyunsuMultilingualNeural",  "Hyunsu",    "ko-KR", true,  "edge")
    )

    // Gemini TTS (online, requer chave Gemini)
    private val geminiVoices = listOf(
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

    // ElevenLabs (online, requer chave própria) — vozes "premade" públicas, modelo
    // eleven_multilingual_v2 (cobre pt-BR entre outros ~29 idiomas).
    private val elevenLabsVoices = listOf(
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
        VoiceOption(
            "elevenlabs-$id", nome, "multilingual", masculina, "elevenlabs",
            description = desc
        )
    }

    // Motor compatível com OpenAI (/v1/audio/speech): vozes padrão da OpenAI (gpt-4o-mini-tts / tts-1).
    // Se o usuário informar vozes personalizadas em Ajustes (ex.: servidor local na rede),
    // elas substituem a lista padrão para não poluir o seletor.
    private val openAiDefaultVoices = listOf(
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
            "${com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.PREFIXO_VOZ}$id",
            nome,
            "multilingual",
            masculina,
            "openai"
        )
    }

    @Volatile
    private var openAiCustomVoices: List<VoiceOption> = emptyList()

    /** Atualiza as vozes personalizadas do motor compatível com OpenAI (vazio volta às vozes padrão). */
    fun atualizarVozesOpenAi(raw: String) {
        val nomes = com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.parseVozesPersonalizadas(raw)
        openAiCustomVoices = nomes.map { nome ->
            VoiceOption(
                id = "${com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.PREFIXO_VOZ}$nome",
                name = nome,
                language = "multilingual",
                isMale = false,
                engine = "openai",
                generoConhecido = false
            )
        }
    }

    private fun openAiVoices(): List<VoiceOption> =
        openAiCustomVoices.ifEmpty { openAiDefaultVoices }

    // Azure Speech (BYOK): vozes Neural oficiais PT-BR, PT-PT, EN e ES (500k chars/mês no plano gratuito).
    private val azureVoices = listOf(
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
        VoiceOption(
            "${com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.PREFIXO_VOZ}$id",
            nome,
            idioma,
            masculina,
            "azure"
        )
    }

    // ──────────────────────────────────────────────────────────────────────────
    //  Pacotes de download locais (RN-3 / T2.1): UM download habilita N vozes.
    //  Registro é copy-on-write — a Parte B (BYOM) registra pacotes em runtime via
    //  [registrarPacoteLocal] sem tocar nesta lista.
    // ──────────────────────────────────────────────────────────────────────────

    private val supertonicNomesFem = listOf("Clara", "Helena", "Marina", "Beatriz", "Isabela")
    private val supertonicNomesMasc = listOf("Lucas", "Pedro", "Gabriel", "Mateus", "Daniel")
    private val supertonicV3NomesFem = listOf("Letícia", "Amanda", "Fernanda", "Bianca", "Renata")
    private val supertonicV3NomesMasc = listOf("Thiago", "Rodrigo", "Leonardo", "Vinícius", "Eduardo")

    // Supertonic (offline, ONNX, ~300MB — pacote V2 multilíngue en/ko/es/pt/fr).
    // As 10 vozes PT-BR (F1–F5 e M1–M5) usam estilos embutidos no APK
    // (assets/supertonic/v2/voice_styles); só o modelo precisa de download.
    private val supertonicVoices: List<VoiceOption> = buildList {
        add(
            VoiceOption(
                "supertonic-f1", supertonicNomesFem[0], "multilingual", false, "onnx",
                description = "Voz feminina multilíngue · Supertonic 2"
            )
        )
        add(
            VoiceOption(
                "supertonic-m1", supertonicNomesMasc[0], "multilingual", true, "onnx",
                description = "Voz masculina multilíngue · Supertonic 2"
            )
        )
        for (n in 1..SUPERTONIC_STYLES_PER_GENDER) {
            add(
                VoiceOption(
                    "supertonic-f$n-pt", supertonicNomesFem[n - 1], "pt-BR", false, "onnx",
                    description = "Voz feminina em Português · Supertonic 2 · estilo embutido no app"
                )
            )
        }
        for (n in 1..SUPERTONIC_STYLES_PER_GENDER) {
            add(
                VoiceOption(
                    "supertonic-m$n-pt", supertonicNomesMasc[n - 1], "pt-BR", true, "onnx",
                    description = "Voz masculina em Português · Supertonic 2 · estilo embutido no app"
                )
            )
        }
    }

    // Supertonic 3 (offline, ONNX, ~400MB — pacote V3 multilíngue com 31 idiomas, 44,1 kHz).
    // Nomes distintos dos do V2 para coexistirem no seletor sem ambiguidade.
    private val supertonicV3Voices: List<VoiceOption> = buildList {
        add(
            VoiceOption(
                "supertonic-v3-f1", supertonicV3NomesFem[0], "multilingual", false, "onnx",
                description = "Voz feminina multilíngue · Supertonic 3"
            )
        )
        add(
            VoiceOption(
                "supertonic-v3-m1", supertonicV3NomesMasc[0], "multilingual", true, "onnx",
                description = "Voz masculina multilíngue · Supertonic 3"
            )
        )
        for (n in 1..SUPERTONIC_STYLES_PER_GENDER) {
            add(
                VoiceOption(
                    "supertonic-v3-f$n-pt", supertonicV3NomesFem[n - 1], "pt-BR", false, "onnx",
                    description = "Voz feminina em Português · Supertonic 3"
                )
            )
        }
        for (n in 1..SUPERTONIC_STYLES_PER_GENDER) {
            add(
                VoiceOption(
                    "supertonic-v3-m$n-pt", supertonicV3NomesMasc[n - 1], "pt-BR", true, "onnx",
                    description = "Voz masculina em Português · Supertonic 3"
                )
            )
        }
    }

    // Paradee-8M pt-BR (offline, processo :paradee, pacote "paradee-ptbr" de 17 MB). Dora e Alex
    // mantêm os ids "kokoro-*" e o engine "kokoro"; só o motor de síntese e o pacote mudam (ver
    // KokoroTtsEngine.synthesize e planejamento/PARADEE_FASE1_PLANO.md).
    private val paradeeVoices = listOf(
        VoiceOption(
            "kokoro-pf-dora", "Dora", "pt-BR", false, "kokoro",
            description = "Voz Paradee (offline, rápida) · Português do Brasil"
        ),
        VoiceOption(
            "kokoro-pm-alex", "Alex", "pt-BR", true, "kokoro",
            description = "Voz Paradee (offline, rápida) · Português do Brasil"
        )
    )

    // Paradee-8M v1.3 (offline, processo :paradee, pacote único "paradee-v13" de ~9 MB):
    // quatro vozes em inglês já conhecidas do catálogo + Alex em espanhol.
    private val paradeeV13Voices = listOf(
        VoiceOption(
            "kokoro-en-af-heart", "Heart", "en-US", false, "kokoro",
            description = "Voz Paradee (offline, rápida) · Inglês (EUA)"
        ),
        VoiceOption(
            "kokoro-en-bf-isabella", "Isabella", "en-GB", false, "kokoro",
            description = "Voz Paradee (offline, rápida) · Inglês (Reino Unido)"
        ),
        VoiceOption(
            "kokoro-en-am-puck", "Puck", "en-US", true, "kokoro",
            description = "Voz Paradee (offline, rápida) · Inglês (EUA)"
        ),
        VoiceOption(
            "kokoro-en-bm-fable", "Fable", "en-GB", true, "kokoro",
            description = "Voz Paradee (offline, rápida) · Inglês (Reino Unido)"
        ),
        VoiceOption(
            "kokoro-em-alex", "Alex", "es-ES", true, "kokoro",
            description = "Voz Paradee (offline, rápida) · Espanhol"
        )
    )

    // Tiny-Voca PT-BR (offline, processo :tinyvoca, ~21 MB por pacote): vozes leves e rápidas, de timbre
    // um pouco metalizado; Paradee e Kokoro seguem como as vozes de qualidade. As prévias vêm embarcadas
    // em `assets/previas/` (antes do download); com o pacote instalado, o ▶ sintetiza localmente.
    private fun vozesTinyVoca(pacoteId: String, rotulo: String): List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.todas.filter { it.pacoteId == pacoteId }.map { spec ->
            VoiceOption(
                spec.voiceId, spec.nomePtBr,
                "pt-BR", spec.indiceVoz != 0, "kokoro",
                description = "Voz Tiny-Voca $rotulo (leve e rápida, offline) · Português do Brasil"
            )
        }

    private fun vozesKitten(pacoteId: String): List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.KittenVozes.todas.filter { it.pacoteId == pacoteId }.map { spec ->
            val idiomaNome = when (spec.idiomaTag) {
                "pt-BR" -> "Português do Brasil"
                "en-US" -> "Inglês (EUA)"
                else -> "Espanhol"
            }
            val perfil = when (spec.familia) {
                "Pico" -> "ultraleve e rápida, offline"
                else -> "equilibrada, offline"
            }
            VoiceOption(
                spec.voiceId,
                spec.nomeExibicao,
                spec.idiomaTag,
                spec.masculina,
                "kokoro",
                description = "Voz KittenTTS 2 ${spec.familia} ($perfil) · $idiomaNome"
            )
        }

    // MMS-TTS Português (offline, Sherpa-ONNX local, VITS — V6 Parte A, ~100MB).
    // Voz única (modelo single-speaker do Meta) — id "main-pt" é o vozIdInterno que o
    // BYOMManager reconstrói a partir do manifesto.json do bundle (id "main" + sufixo "-pt"
    // porque idioma começa com "pt" — ver BYOMManager.resolver/construirPacote). Roteia pelo
    // MESMO caminho BYOM do KokoroTtsEngine (voiceId com "::"), arquitetura "vits" — não é um
    // motor novo, reaproveita o suporte a VITS que a Parte B já trouxe.
    private val mmsPtVoices = listOf(
        VoiceOption(
            "mms-por::main-pt", "Vera", "pt-BR", false, "kokoro",
            description = "Voz MMS-TTS (Meta, Sherpa-ONNX local) · Português · CC-BY-NC 4.0"
        )
    )

    // Pocket TTS 3.3 (ONNX INT8, presets públicos fixos, sem áudio de referência/clonagem).
    // Cada língua baixa seu próprio pacote para que a lista possa priorizar o locale do app e
    // não induza o usuário a escolher uma voz treinada para outra língua.
    private val pocketVoices = listOf(
        VoiceOption(
            "pocket-ptbr-rafael", "Rafael", "pt-BR", true, "pocket",
            description = "Pocket TTS 3.3 · Português · preset público fixo · offline"
        ),
        VoiceOption(
            "pocket-en-alba", "Alba", "en-US", false, "pocket",
            description = "Pocket TTS 3.3 · English · fixed public preset · offline"
        ),
        VoiceOption(
            "pocket-es-lola", "Lola", "es-ES", false, "pocket",
            description = "Pocket TTS 3.3 · Español · preset público fijo · offline"
        )
    )

    // Phonon (Gradium; vozes preset fixas, offline, processo :phonon). Dois pacotes: o multilíngue
    // (pt, en e es) e o só em português. Os modelos são CC BY-NC 4.0: só uso não comercial.
    private fun vozesPhonon(pacoteId: String): List<VoiceOption> {
        val nomeCurto = if (pacoteId == PhononVozes.PACOTE_PT) "Phonon 40M PT" else "Phonon 40M"
        return PhononVozes.doPacote(pacoteId).map { v ->
            val (locale, rotulo) = when (v.idioma) {
                "pt" -> "pt-BR" to "Português do Brasil"
                "es" -> "es-ES" to "Español"
                else -> "en-US" to "English"
            }
            VoiceOption(
                v.voiceId, v.nome, locale, !v.feminina, "phonon",
                description = "$nomeCurto · $rotulo · offline · uso não comercial"
            )
        }
    }

    // ZONOS3-Mini (Zyphra; offline, processo :zonos). Um pacote cobre pt, en e es; só aparece em
    // celular compatível (ZonosCompatibilidade, via PacoteVozes.compativel).
    private val zonosVoices: List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.ZonosVozes.todas.map { v ->
            val rotulo = when (v.idioma) {
                "pt" -> "Português do Brasil"
                "es" -> "Español"
                else -> "English"
            }
            val estilo = v.estilo?.let { " · $it" }.orEmpty()
            VoiceOption(
                v.voiceId, v.nome, v.locale, !v.feminina, "zonos",
                description = "ZONOS3-Mini · $rotulo$estilo · offline"
            )
        }

    // Pokka (Apache-2.0; offline, processo :pokka). Dois pacotes (Mini e 421M) com as mesmas 23 vozes em
    // pt, en e es; cada modelo soa diferente, e o id da voz leva o pacote (ex.: pokka-421m-pt-alice).
    private fun vozesPokka(pacoteId: String): List<VoiceOption> {
        val modelo = if (pacoteId == PokkaVozes.PACOTE_421M) "Pokka 421M" else "Pokka Mini"
        return PokkaVozes.doPacote(pacoteId).map { v ->
            val rotulo = when (v.idioma) {
                "pt" -> "Português do Brasil"
                "es" -> "Español"
                else -> "English"
            }
            VoiceOption(
                v.voiceId, v.nome, v.locale, !v.feminina, "pokka",
                description = "$modelo · $rotulo · offline"
            )
        }
    }

    private val mossVoices4: List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.MossVozes.vozes4.map { v ->
            VoiceOption(v.voiceId, v.nome, "pt-BR", !v.feminina, "moss",
                description = "MOSS Nano · Português do Brasil · offline · clonagem de voz")
        }

    private val mossVoicesIasmin: List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.MossVozes.vozesIasmin.map { v ->
            VoiceOption(v.voiceId, v.nome, "pt-BR", !v.feminina, "moss",
                description = "MOSS Nano · fine-tune PT-BR Iasmin · offline")
        }

    // NeuTTS Mini 1 (Neuphonic; offline, processo :neutts, word timings nativos, clonagem local).
    // Pesos sob NeuTTS Open License 1.1 (repositório fechado no Hugging Face, fora da GPL-3.0).
    private val neuTtsVoices: List<VoiceOption> =
        com.jonjonesbr.audiobookgen.tts.NeuTtsVozes.todas.map { v ->
            val (locale, rotulo) = when {
                v.idioma == "pt" && v.embutidaNoApk -> "pt-BR" to "Português do Brasil"
                v.idioma == "pt" -> "pt-BR" to "Português"
                v.idioma == "es" -> "es-ES" to "Español"
                else -> "en-US" to "English"
            }
            VoiceOption(
                v.voiceId, v.nome, locale, !v.feminina, "neutts",
                description = "NeuTTS Mini 1 · $rotulo · offline · destaque palavra por palavra"
            )
        }

    private fun pacoteMoss(id: String, nomeExibicao: String, vozes: List<VoiceOption>): PacoteVozes {
        val total = com.jonjonesbr.audiobookgen.tts.MossModelManager.bytesDoPacote(id)
        return PacoteVozes(
            id = id,
            engine = "moss",
            nomeExibicao = nomeExibicao,
            tamanhoDownloadMb = (total / 1_000_000L).toInt().coerceAtLeast(1),
            vozes = vozes,
            isPronto = { ctx -> com.jonjonesbr.audiobookgen.tts.MossModelManager.isReady(ctx, id) },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.MossModelManager.tamanhoOcupado(ctx, id)
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.MossModelManager.download(ctx, id) { fracao ->
                    progresso("Baixando $nomeExibicao", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> com.jonjonesbr.audiobookgen.tts.MossModelManager.delete(ctx, id) },
            idiomas = listOf("pt"),
        )
    }

    private fun pacotePhonon(
        pacoteId: String,
        nomeExibicao: String,
        rotuloDownload: String,
        tamanhoDownloadMb: Int,
        idiomas: List<String>,
    ): PacoteVozes {
        val total = PhononVozes.bytesDoPacote(pacoteId)
        return PacoteVozes(
            id = pacoteId,
            engine = "phonon",
            nomeExibicao = nomeExibicao,
            tamanhoDownloadMb = tamanhoDownloadMb,
            vozes = vozesPhonon(pacoteId),
            isPronto = { ctx -> PhononModelManager.isReady(ctx, pacoteId) },
            tamanhoOcupadoBytes = { ctx -> PhononModelManager.tamanhoOcupado(ctx, pacoteId) },
            download = { ctx, progresso ->
                PhononModelManager.download(ctx, pacoteId) { fracao ->
                    progresso(rotuloDownload, fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> PhononModelManager.delete(ctx, pacoteId) },
            idiomas = idiomas,
        )
    }

    private fun pacotePokka(pacoteId: String, nomeExibicao: String, tamanhoDownloadMb: Int): PacoteVozes {
        val total = PokkaModelManager.bytesDoPacote(pacoteId)
        return PacoteVozes(
            id = pacoteId,
            engine = "pokka",
            nomeExibicao = nomeExibicao,
            tamanhoDownloadMb = tamanhoDownloadMb,
            vozes = vozesPokka(pacoteId),
            isPronto = { ctx -> PokkaModelManager.isReady(ctx, pacoteId) },
            tamanhoOcupadoBytes = { ctx -> PokkaModelManager.tamanhoOcupado(ctx, pacoteId) },
            download = { ctx, progresso ->
                PokkaModelManager.download(ctx, pacoteId) { fracao ->
                    progresso("Baixando $nomeExibicao", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> PokkaModelManager.delete(ctx, pacoteId) },
            idiomas = listOf("pt", "en", "es"),
        )
    }

    private fun pacoteParadee(
        id: String,
        nomeExibicao: String,
        tamanhoDownloadMb: Int,
        vozes: List<VoiceOption>,
        idiomas: List<String>,
    ): PacoteVozes {
        val rotuloDownload = "Baixando $nomeExibicao"
        return PacoteVozes(
            id = id,
            engine = "kokoro",
            nomeExibicao = nomeExibicao,
            tamanhoDownloadMb = tamanhoDownloadMb,
            vozes = vozes,
            isPronto = { ctx -> com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.isReady(ctx, id) },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.tamanhoOcupado(ctx, id)
            },
            download = { ctx, progresso ->
                // ParadeeModelManager informa só a fração; o DownloadCentral calcula a fração a partir
                // de bytes/total, então os bytes são derivados aqui.
                val total = com.jonjonesbr.audiobookgen.tts.ParadeeVozes.bytesDoPacote(id)
                com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.download(ctx, id) { fracao ->
                    progresso(rotuloDownload, fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.delete(ctx, id) },
            idiomas = idiomas,
        )
    }

    private fun pacoteTinyVoca(pacoteId: String, rotulo: String): PacoteVozes {
        val rotuloDownload = "Baixando Tiny-Voca $rotulo"
        val gerente = com.jonjonesbr.audiobookgen.tts.TinyVocaModelManager
        return PacoteVozes(
            id = pacoteId,
            engine = "kokoro",
            nomeExibicao = "Tiny-Voca $rotulo · Português do Brasil",
            tamanhoDownloadMb = com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.TAMANHO_DOWNLOAD_MB,
            vozes = vozesTinyVoca(pacoteId, rotulo),
            isPronto = { ctx -> gerente.isReady(ctx, pacoteId) },
            tamanhoOcupadoBytes = { ctx -> gerente.tamanhoOcupado(ctx, pacoteId) },
            download = { ctx, progresso ->
                val total = com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.bytesDoPacote(pacoteId)
                gerente.download(ctx, pacoteId) { fracao ->
                    progresso(rotuloDownload, fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> gerente.delete(ctx, pacoteId) },
            idiomas = listOf("pt-BR"),
        )
    }

    private fun pacoteKitten(pacote: com.jonjonesbr.audiobookgen.tts.KittenVozes.Pacote): PacoteVozes {
        val rotulo = when (pacote.id) {
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_PICO_PT -> "KittenTTS 2 Pico · Português do Brasil"
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_PICO_EN -> "KittenTTS 2 Pico · Inglês (EUA)"
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_PICO_ES -> "KittenTTS 2 Pico · Espanhol"
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_NANO_PT -> "KittenTTS 2 Nano · Português do Brasil"
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_NANO_EN -> "KittenTTS 2 Nano · Inglês (EUA)"
            com.jonjonesbr.audiobookgen.tts.KittenVozes.PACOTE_NANO_ES -> "KittenTTS 2 Nano · Espanhol"
            else -> "KittenTTS 2 · ${pacote.id}"
        }
        val idiomasPacote = when {
            pacote.id.endsWith("-pt") -> listOf("pt-BR")
            pacote.id.endsWith("-en") -> listOf("en-US")
            pacote.id.endsWith("-es") -> listOf("es-ES")
            else -> listOf("pt-BR", "en-US", "es-ES")
        }
        val gerente = com.jonjonesbr.audiobookgen.tts.KittenModelManager
        return PacoteVozes(
            id = pacote.id,
            engine = "kokoro",
            nomeExibicao = rotulo,
            tamanhoDownloadMb = pacote.tamanhoDownloadMb,
            vozes = vozesKitten(pacote.id),
            isPronto = { ctx -> gerente.isReady(ctx, pacote.id) },
            tamanhoOcupadoBytes = { ctx -> gerente.tamanhoOcupado(ctx, pacote.id) },
            download = { ctx, progresso ->
                val total = pacote.bytesEstimados
                gerente.download(ctx, pacote.id) { fracao ->
                    progresso("Baixando $rotulo", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> gerente.delete(ctx, pacote.id) },
            idiomas = idiomasPacote,
        )
    }

    private class CatalogoLocal(val pacotes: List<PacoteVozes>) {
        // A reidratação pode adicionar vários pacotes. Indexe só o retrato que chegar a ser consultado.
        val porVoz by lazy {
            buildMap<String, PacoteVozes> {
                for (pacote in pacotes) {
                    for (voz in pacote.vozes) putIfAbsent(voz.id, pacote)
                }
            }
        }
        val porMotor by lazy { pacotes.groupBy { it.engine } }
        val vozes by lazy { porMotor.mapValues { (_, lista) -> lista.flatMap { it.vozes } } }
    }

    @Volatile
    private var locais = CatalogoLocal(listOf(
        pacotePhonon(
            pacoteId = PhononVozes.PACOTE_ID,
            nomeExibicao = "Phonon 40M · Português, English e Español",
            rotuloDownload = "Baixando Phonon 40M",
            tamanhoDownloadMb = 84,
            idiomas = listOf("pt", "en", "es"),
        ),
        pacotePhonon(
            pacoteId = PhononVozes.PACOTE_PT,
            nomeExibicao = "Phonon 40M PT · Português do Brasil",
            rotuloDownload = "Baixando Phonon 40M PT",
            tamanhoDownloadMb = 78,
            idiomas = listOf("pt"),
        ),
        pacotePokka(
            pacoteId = PokkaVozes.PACOTE_MINI,
            nomeExibicao = "Pokka Mini · Português, English e Español",
            tamanhoDownloadMb = 157,
        ),
        pacotePokka(
            pacoteId = PokkaVozes.PACOTE_421M,
            nomeExibicao = "Pokka 421M · Português, English e Español",
            tamanhoDownloadMb = 492,
        ),
        PacoteVozes(
            id = com.jonjonesbr.audiobookgen.tts.ZonosVozes.PACOTE_ID,
            engine = "zonos",
            nomeExibicao = "ZONOS3-Mini · Português, English e Español",
            tamanhoDownloadMb = 1115,
            vozes = zonosVoices,
            isPronto = { ctx -> com.jonjonesbr.audiobookgen.tts.ZonosModelManager.isReady(ctx) },
            tamanhoOcupadoBytes = { ctx -> com.jonjonesbr.audiobookgen.tts.ZonosModelManager.tamanhoOcupado(ctx) },
            download = { ctx, progresso ->
                val total = com.jonjonesbr.audiobookgen.tts.ZonosModelManager.bytesDoPacote
                com.jonjonesbr.audiobookgen.tts.ZonosModelManager.download(ctx) { fracao ->
                    progresso("Baixando ZONOS3-Mini", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> com.jonjonesbr.audiobookgen.tts.ZonosModelManager.delete(ctx) },
            idiomas = listOf("pt", "en", "es"),
            compativel = { com.jonjonesbr.audiobookgen.tts.ZonosCompatibilidade.suportado },
        ),
        PacoteVozes(
            id = com.jonjonesbr.audiobookgen.tts.NeuTtsVozes.PACOTE_ID,
            engine = "neutts",
            nomeExibicao = "NeuTTS Mini 1 · Português, English e Español",
            tamanhoDownloadMb = com.jonjonesbr.audiobookgen.tts.NeuTtsVozes.TAMANHO_PACOTE_MB,
            vozes = neuTtsVoices,
            isPronto = { ctx -> com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager.isReady(ctx) },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager.tamanhoOcupado(ctx)
            },
            download = { ctx, progresso ->
                val total = com.jonjonesbr.audiobookgen.tts.NeuTtsVozes.bytesEstimadosPacote
                com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager.download(ctx) { fracao ->
                    progresso("Baixando NeuTTS Mini 1", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager.delete(ctx) },
            idiomas = listOf("pt", "en", "es"),
        ),
        pacoteMoss(
            id = com.jonjonesbr.audiobookgen.tts.MossVozes.PACOTE_ID,
            nomeExibicao = "MOSS Nano · 4 vozes PT-BR",
            vozes = mossVoices4,
        ),
        pacoteMoss(
            id = com.jonjonesbr.audiobookgen.tts.MossVozes.PACOTE_IASMIN,
            nomeExibicao = "MOSS Nano · Iasmin PT-BR",
            vozes = mossVoicesIasmin,
        ),
        PacoteVozes(
            id = "supertonic-m1",
            engine = "onnx",
            nomeExibicao = "Supertonic 2 (ONNX local)",
            tamanhoDownloadMb = 300,
            vozes = supertonicVoices,
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.OnnxModelManager(ctx)
                    .isModelDownloaded("supertonic-m1")
            },
            tamanhoOcupadoBytes = { ctx ->
                tamanhoDiretorioEmBytes(java.io.File(ctx.filesDir, "v2"))
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.downloadV2(ctx, progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.deleteVersion(ctx, "v2")
                // Estilos embutidos voltam com o APK (mesmo comportamento do
                // deleteAllOfflineModels do OnnxModelManager).
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.copyBundledVoiceStyles(ctx, "v2")
            }
        ),
        PacoteVozes(
            id = "supertonic-v3",
            engine = "onnx",
            nomeExibicao = "Supertonic 3 (ONNX local)",
            tamanhoDownloadMb = 400,
            vozes = supertonicV3Voices,
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.isV3Ready(ctx)
            },
            tamanhoOcupadoBytes = { ctx ->
                tamanhoDiretorioEmBytes(java.io.File(ctx.filesDir, "v3"))
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.downloadV3(ctx, progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.deleteVersion(ctx, "v3")
            }
        ),
        // Supertonic V1 (inglês, opcional). Sem vozes próprias: as F1/M1 continuam no pacote V2 e o
        // motor escolhe o V1 por texto (domain/VersaoSupertonic). Só aparece no filtro de inglês.
        PacoteVozes(
            id = "supertonic-v1",
            engine = "onnx",
            nomeExibicao = "Supertonic (inglês)",
            tamanhoDownloadMb = 255,
            vozes = emptyList(),
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.isV1Ready(ctx)
            },
            tamanhoOcupadoBytes = { ctx ->
                tamanhoDiretorioEmBytes(java.io.File(ctx.filesDir, "v1"))
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.downloadV1(ctx, progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager.deleteVersion(ctx, "v1")
            },
            idiomas = listOf("en-US")
        ),
        // Paradee (Dora e Alex): primeiro pacote do engine "kokoro", então defaultFor("kokoro") segue Dora.
        pacoteParadee(
            id = com.jonjonesbr.audiobookgen.tts.ParadeeVozes.PACOTE_ID,
            nomeExibicao = "Paradee · Português do Brasil",
            tamanhoDownloadMb = 17,
            vozes = paradeeVoices,
            idiomas = listOf("pt-BR")
        ),
        pacoteParadee(
            id = com.jonjonesbr.audiobookgen.tts.ParadeeVozes.PACOTE_ID_V13,
            nomeExibicao = "Paradee · Inglês e Espanhol",
            tamanhoDownloadMb = 9,
            vozes = paradeeV13Voices,
            idiomas = listOf("en-US", "en-GB", "es-ES")
        ),
        pacoteTinyVoca(com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.PACOTE_HAPLE, "Haple"),
        pacoteTinyVoca(com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.PACOTE_SEMFENCE, "SemFence"),
    ) + com.jonjonesbr.audiobookgen.tts.KittenVozes.pacotes.map(::pacoteKitten) + listOf(
        PacoteVozes(
            id = "mms-por",
            engine = "kokoro",
            nomeExibicao = "MMS-TTS Português (Sherpa-ONNX local)",
            tamanhoDownloadMb = 100,
            vozes = mmsPtVoices,
            isPronto = { ctx -> com.jonjonesbr.audiobookgen.tts.MmsPtModelManager.isReady(ctx) },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.MmsPtModelManager.tamanhoOcupado(ctx)
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.MmsPtModelManager.download(ctx, progresso)
            },
            delete = { ctx -> com.jonjonesbr.audiobookgen.tts.MmsPtModelManager.delete(ctx) },
            ocultoSemInstalacao = true
        )
    ) + listOf(
        PacoteVozes(
            id = "pocket-ptbr-int8",
            engine = "pocket",
            nomeExibicao = "Pocket TTS · Português do Brasil",
            tamanhoDownloadMb = 132,
            vozes = listOf(pocketVoices[0]),
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.isReady(ctx, "pocket-ptbr-int8")
            },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.tamanhoOcupado(ctx, "pocket-ptbr-int8")
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.download(ctx, "pocket-ptbr-int8", progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.delete(ctx, "pocket-ptbr-int8")
            }
        ),
        PacoteVozes(
            id = "pocket-en-int8",
            engine = "pocket",
            nomeExibicao = "Pocket TTS · English",
            tamanhoDownloadMb = 132,
            vozes = listOf(pocketVoices[1]),
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.isReady(ctx, "pocket-en-int8")
            },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.tamanhoOcupado(ctx, "pocket-en-int8")
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.download(ctx, "pocket-en-int8", progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.delete(ctx, "pocket-en-int8")
            }
        ),
        PacoteVozes(
            id = "pocket-es-int8",
            engine = "pocket",
            nomeExibicao = "Pocket TTS · Español",
            tamanhoDownloadMb = 132,
            vozes = listOf(pocketVoices[2]),
            isPronto = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.isReady(ctx, "pocket-es-int8")
            },
            tamanhoOcupadoBytes = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.tamanhoOcupado(ctx, "pocket-es-int8")
            },
            download = { ctx, progresso ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.download(ctx, "pocket-es-int8", progresso)
            },
            delete = { ctx ->
                com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager.delete(ctx, "pocket-es-int8")
            }
        )
    ) + com.jonjonesbr.audiobookgen.tts.PiperVitsModelManager.pacotes())

    /** Latch da reidratação em segundo plano; null = nada a esperar. */
    @Volatile
    private var reidratacao: java.util.concurrent.CountDownLatch? = null

    /** Thread que roda a reidratação. Ela nunca espera o próprio latch (evita deadlock). */
    @Volatile
    private var threadReidratadora: Thread? = null

    /**
     * Roda [bloco] (que registra pacotes no catálogo) em segundo plano, para não travar o cold
     * start. Leituras do catálogo feitas enquanto o bloco roda esperam o fim dele (com timeout),
     * assim nunca veem pacotes faltando. Escritas não esperam.
     */
    fun reidratarEmSegundoPlano(bloco: () -> Unit) {
        val latch = java.util.concurrent.CountDownLatch(1)
        reidratacao = latch
        // A thread é criada parada e atribuída antes do start: assim quem lê o catálogo já sabe
        // qual thread é a reidratadora desde a primeira instrução dela (sem corrida).
        val reidratadora = kotlin.concurrent.thread(start = false, name = "voice-rehydrate") {
            try {
                bloco()
            } catch (t: Throwable) {
                Log.e("VoiceCatalog", "Falha ao reidratar vozes em segundo plano", t)
            } finally {
                latch.countDown()
            }
        }
        threadReidratadora = reidratadora
        reidratadora.start()
    }

    /** Espera a reidratação terminar (no máximo 5 s). Não espera quem é a própria reidratadora. */
    private fun aguardarReidratacao() {
        val latch = reidratacao ?: return
        if (latch.count == 0L || Thread.currentThread() === threadReidratadora) return
        val inicio = System.nanoTime()
        var estourou = false
        try {
            estourou = !latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        // Só medição: a espera continua igual. Espera longa ou estouro de tempo deixa rastro no arquivo de erro.
        val esperaMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio)
        // Um registro por processo basta para medir; várias leituras seguidas não enchem a pasta de erros.
        if (deveRegistrarEspera(esperaMs, estourou) && esperaJaRegistrada.compareAndSet(false, true)) {
            registrarEsperaReidratacao(esperaMs, estourou)
        }
    }

    private val esperaJaRegistrada = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Grava no arquivo de erro quanto durou a espera pela reidratação, se foi na thread principal e se estourou. */
    private fun registrarEsperaReidratacao(esperaMs: Long, estourou: Boolean) {
        val naThreadPrincipal = Looper.myLooper() == Looper.getMainLooper()
        CrashLogWriter.log(
            null,
            "esperaReidratacaoVozes",
            "espera=${esperaMs}ms, naThreadPrincipal=$naThreadPrincipal, estourou=$estourou"
        )
    }

    /** Registra um pacote de vozes local em runtime (Parte B — BYOM). Copy-on-write. */
    @Synchronized
    fun registrarPacoteLocal(pacote: PacoteVozes) {
        if (locais.pacotes.none { it.id == pacote.id }) {
            locais = CatalogoLocal(locais.pacotes + pacote)
        }
    }

    /** Remove um pacote registrado em runtime (gestão de modelos — Parte B/BYOM). */
    @Synchronized
    fun removerPacoteLocal(id: String) {
        locais = CatalogoLocal(locais.pacotes.filterNot { it.id == id })
    }

    /** Voz → pacote que a habilita (1 download → N vozes). Null = sem download (nuvem). */
    fun pacoteDaVoz(vozId: String): PacoteVozes? {
        aguardarReidratacao()
        return locais.porVoz[vozId]
    }

    fun pacotesDoEngine(engine: String): List<PacoteVozes> {
        aguardarReidratacao()
        return locais.porMotor[engine].orEmpty()
    }

    /** Todos os pacotes registrados (built-ins + BYOM em runtime) — gestão de Ajustes. */
    fun pacotesRegistrados(): List<PacoteVozes> {
        aguardarReidratacao()
        return locais.pacotes
    }

    private fun vozesDosPacotes(engine: String): List<VoiceOption> {
        aguardarReidratacao()
        return locais.vozes[engine].orEmpty()
    }

    // ──────────────────────────────────────────────────────────────────────────
    //  API pública
    // ──────────────────────────────────────────────────────────────────────────

    fun forEngine(engine: String): List<VoiceOption> = when (MotorTts.deId(engine)) {
        MotorTts.EDGE -> edgeVoices
        MotorTts.GEMINI -> geminiVoices
        MotorTts.ELEVENLABS -> elevenLabsVoices
        MotorTts.OPENAI -> openAiVoices()
        MotorTts.AZURE -> azureVoices
        else -> vozesDosPacotes(engine).ifEmpty { edgeVoices }
    }

    /** Voice options exposed by the main in-app selector (Android voices have a separate flow). */
    fun forVoiceSelection(): List<VoiceOption> =
        listOf(
            "phonon", "pokka", "zonos", "neutts", "moss", "onnx", "kokoro", "pocket",
            "edge", "gemini", "elevenlabs", "openai", "azure"
        ).flatMap(::forEngine)

    fun defaultFor(engine: String): VoiceOption = forEngine(engine).first()

    /** Indica se [voiceId] pertence de fato ao motor [motor] (inclui Edge/Gemini sem prefixo). */
    fun vozPertenceAoMotor(voiceId: String?, motor: String): Boolean {
        val id = voiceId?.takeIf { it.isNotBlank() } ?: return false
        return when (MotorTts.deId(motor)) {
            MotorTts.ANDROID -> com.jonjonesbr.audiobookgen.tts.AndroidVoiceId.isAndroidVoice(id)
            MotorTts.GEMINI -> find("gemini", id) != null
            MotorTts.EDGE -> effectiveEngine(id, motor) == motor && find("gemini", id) == null
            else -> effectiveEngine(id, "") == motor
        }
    }

    /**
     * Garante uma voz compatível com [motor]: mantém [vozAtual] se já pertencer a [motor];
     * caso contrário retorna a voz padrão de [motor] (ou null para Android, cuja voz vem do aparelho).
     */
    fun vozCompativelComMotor(vozAtual: String?, motor: String): String? = when {
        vozPertenceAoMotor(vozAtual, motor) -> vozAtual
        MotorTts.deId(motor) == MotorTts.ANDROID -> null
        else -> defaultFor(motor).id
    }

    /**
     * Separa vozes explicitamente identificadas com o idioma do app das demais.
     * Para português sem região, o app prioriza pt-BR; uma voz genérica "pt" ou
     * multilíngue não é apresentada como especificamente brasileira.
     */
    fun agruparPorIdiomaPreferido(
        voices: List<VoiceOption>,
        idiomaPreferido: String?
    ): GruposVozesPorIdioma {
        val preferido = parseLanguageTag(idiomaPreferido)?.let { locale ->
            if (locale.language.equals("pt", ignoreCase = true) && locale.country.isBlank()) {
                Locale.forLanguageTag("pt-BR")
            } else {
                locale
            }
        }
        val (recomendadas, outras) = if (preferido == null) {
            emptyList<VoiceOption>() to voices
        } else {
            voices.partition { voice ->
                if (voice.isGenerico) return@partition false
                val localeVoz = parseLanguageTag(voice.language) ?: return@partition false
                localeVoz.language.equals(preferido.language, ignoreCase = true) &&
                    (preferido.country.isBlank() ||
                        localeVoz.country.equals(preferido.country, ignoreCase = true))
            }
        }
        return GruposVozesPorIdioma(
            idiomaPreferido = preferido?.toLanguageTag(),
            recomendadas = recomendadas,
            outras = outras
        )
    }

    private fun parseLanguageTag(tag: String?): Locale? {
        val normalized = tag?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() }
            ?: return null
        if (normalized.equals("multilingual", ignoreCase = true)) return null
        return Locale.forLanguageTag(normalized).takeIf {
            it.language.isNotBlank() && !it.language.equals("und", ignoreCase = true)
        }
    }

    fun find(engine: String, id: String?): VoiceOption? =
        forEngine(engine).firstOrNull { it.id == id }

    /** Busca uma voz pelo ID em todos os engines (útil ao trocar de motor TTS). */
    fun findAny(id: String?): VoiceOption? {
        if (id == null) return null
        aguardarReidratacao()
        return edgeVoices.firstOrNull { it.id == id }
            ?: geminiVoices.firstOrNull { it.id == id }
            ?: elevenLabsVoices.firstOrNull { it.id == id }
            ?: openAiVoices().firstOrNull { it.id == id }
            ?: openAiDefaultVoices.firstOrNull { it.id == id }
            ?: azureVoices.firstOrNull { it.id == id }
            ?: locais.porVoz[id]?.vozes?.firstOrNull { it.id == id }
    }

    private val PREFIXOS_MOTOR = listOf(
        "supertonic-" to "onnx",
        "kokoro-" to "kokoro",
        "tinyvoca-" to "kokoro",
        "kitten-" to "kokoro",
        "byom-" to "kokoro",
        "mms-por::" to "kokoro",
        "pocket-" to "pocket",
        "phonon-" to "phonon",
        "pokka-" to "pokka",
        "zonos3-" to "zonos",
        "moss-ptbr-" to "moss",
        "neutts-" to "neutts",
        "elevenlabs-" to "elevenlabs",
        "openai-" to "openai",
        "azure-" to "azure",
    )

    /**
     * Resolve o motor que realmente vai sintetizar [voiceId], que pode divergir do motor salvo
     * em preferências ([fallbackMotor]). Vozes de pacote local resolvem pelo PACOTE (BYOM e
     * motores novos herdam isso automaticamente); nuvem/Android resolvem por prefixo.
     */
    fun effectiveEngine(voiceId: String, fallbackMotor: String): String =
        // Pacote primeiro (cobre BYOM/motores novos sem prefixo); depois os prefixos legados
        // exatos do pré-T2.1 — equivalência ESTRITA também para ids de prefixo fora do
        // catálogo (ex.: voz supertonic salva em prefs de versão antiga com voz removida).
        pacoteDaVoz(voiceId)?.engine
            ?: if (com.jonjonesbr.audiobookgen.tts.AndroidVoiceId.isAndroidVoice(voiceId)) {
                "android"
            } else {
                PREFIXOS_MOTOR.firstOrNull { (prefixo, _) -> voiceId.startsWith(prefixo) }?.second
                    ?: fallbackMotor
            }

    /** Retorna a raiz do modelo/pacote que a voz compartilha (ex.: kokoro-pf-dora → "paradee-ptbr"). */
    fun modelRootId(voiceId: String): String {
        pacoteDaVoz(voiceId)?.let { return it.id }
        return when {
            voiceId.startsWith("supertonic-v3-") -> "supertonic-v3"
            voiceId.startsWith("supertonic-") -> "supertonic-m1"
            voiceId.startsWith("kokoro-") -> {
                val migrada = com.jonjonesbr.audiobookgen.tts.ParadeeVozes.migrarVozKokoroRemovida(voiceId)
                pacoteDaVoz(migrada)?.id ?: com.jonjonesbr.audiobookgen.tts.ParadeeVozes.PACOTE_ID
            }
            else -> voiceId
        }
    }

    /**
     * Prontidão de download da voz: delega ao PACOTE (todas as vozes do mesmo pacote ficam
     * prontas juntas). Voz de nuvem (sem pacote) = sempre pronto.
     */
    fun modeloProntoParaVoz(vozId: String, context: Context): Boolean =
        pacoteDaVoz(vozId)?.isPronto?.invoke(context) ?: true

    /**
     * Regra de catálogo (pura, testável): pacote [PacoteVozes.ocultoSemInstalacao] só entra nas
     * listas de download/seleção quando instalado. [instalado] é lazy: só consulta o disco se
     * o pacote for oculto.
     */
    fun visivelParaDownload(ocultoSemInstalacao: Boolean, instalado: () -> Boolean): Boolean =
        !ocultoSemInstalacao || instalado()

    /**
     * Regra de catálogo (pura, testável): pacote incompatível com o aparelho (ex.: ZONOS3-Mini sem
     * processador ou memória) some das listas, mesmo que tenha sido baixado. Fora isso vale
     * [visivelParaDownload].
     */
    fun visivelNoCatalogo(compativel: Boolean, ocultoSemInstalacao: Boolean, instalado: () -> Boolean): Boolean =
        compativel && visivelParaDownload(ocultoSemInstalacao, instalado)

    /** Pacotes que a Central de downloads e o card "Vozes offline" de Ajustes exibem. */
    fun pacotesVisiveis(context: Context): List<PacoteVozes> =
        pacotesRegistrados().filter { pacote ->
            visivelNoCatalogo(pacote.compativel(), pacote.ocultoSemInstalacao) { pacote.isPronto(context) }
        }

    /** Remove do seletor as vozes de pacotes incompatíveis ou ocultos e não instalados ([visivelNoCatalogo]). */
    fun vozesVisiveis(vozes: List<VoiceOption>, context: Context): List<VoiceOption> {
        val idsOcultos = pacotesRegistrados()
            .filterNot { pacote ->
                visivelNoCatalogo(pacote.compativel(), pacote.ocultoSemInstalacao) { pacote.isPronto(context) }
            }
            .flatMap { pacote -> pacote.vozes.map { it.id } }
            .toSet()
        return vozes.filterNot { it.id in idsOcultos }
    }

    private const val PREVIEW_TEXT_PT = "Olá! Esta é uma prévia da voz selecionada para a leitura do seu livro."
    private const val PREVIEW_TEXT_EN = "Hello! This is a preview of the selected voice for reading your book."
    private const val PREVIEW_TEXT_ES = "¡Hola! Esta es una vista previa de la voz seleccionada para leer tu libro."
    private const val PREVIEW_TEXT_FR = "Bonjour ! Voici un aperçu de la voix choisie pour la lecture de votre livre."
    private const val PREVIEW_TEXT_DE = "Hallo! Dies ist eine Vorschau der gewählten Stimme zum Vorlesen Ihres Buches."
    private const val PREVIEW_TEXT_IT = "Ciao! Questa è un'anteprima della voce scelta per la lettura del tuo libro."
    private const val PREVIEW_TEXT_KO = "안녕하세요! 선택한 목소리로 책을 읽어드리는 미리듣기입니다."

    /**
     * URL remota do clipe de preview (HF, mesmo repo do bundle) para as famílias que têm
     * clipe publicado: Supertonic, Kokoro (incl. kokoro-en-*) e MMS-por. Piper e Pocket (e ids
     * desconhecidos) devolvem null: não têm URL remota, só asset embarcado (Piper) ou nada (Pocket).
     * O nome do arquivo remoto é o mesmo de [previewAssetName]. O app usa a URL só como fallback,
     * quando o asset embarcado não existe para a voz.
     */
    fun previewClipUrl(vozId: String, idioma: String = IDIOMA_PREVIA_SUPERTONIC): String? {
        val remota = regexVozSupertonic.matches(vozId) ||
            com.jonjonesbr.audiobookgen.tts.ParadeeVozes.ehParadee(vozId) ||
            vozId == ID_VOZ_MMS_PT
        if (!remota) return null
        val nomeArquivo = previewAssetName(vozId, idioma) ?: return null
        return "${com.jonjonesbr.audiobookgen.tts.KokoroModelManager.BASE_URL}/$nomeArquivo"
    }

    /**
     * Nome do clipe de preview de [vozId] em `assets/previas/` (embarcado no APK), ou null se a
     * voz não tem clipe. Convenção por família:
     * - Supertonic: `supertonic-preview-<estilo>-<idioma>.mp3` (estilo = f1..f5/m1..m5, sem o
     *   prefixo `supertonic-` e sem `-pt`; idioma = pt/es/en via [idiomaPreviaSupertonic]).
     *   Os estilos `-pt` têm só o clipe pt; f1/m1 multilíngues têm um clipe por idioma.
     * - Paradee (`kokoro-*` em [ParadeeVozes]): `kokoro-preview-<id sem "kokoro-">.mp3`
     *   (ex.: kokoro-en-af-heart → kokoro-preview-en-af-heart.mp3; kokoro-pf-dora →
     *   kokoro-preview-pf-dora.mp3).
     * - Tiny-Voca (`tinyvoca-*` em [TinyVocaVozes]): `tinyvoca-preview-<id sem "tinyvoca-">.mp3`
     *   (ex.: tinyvoca-haple-f → tinyvoca-preview-haple-f.mp3).
     * - ZONOS3-Mini (`zonos3-*` em [ZonosVozes]): `zonos-preview-<id sem "zonos3-">.mp3`
     *   (ex.: zonos3-pt-leonor → zonos-preview-pt-leonor.mp3).
     * - Pokka (`pokka-*` em [PokkaVozes]): `pokka-preview-<id sem "pokka-">.mp3`
     *   (ex.: pokka-mini-pt-alice → pokka-preview-mini-pt-alice.mp3).
     * - MMS-por (`mms-por::main-pt`): `mms-preview-main-pt.mp3`.
     * - Piper (`<idDoPacote>::main` ou `::main-pt`, pacotes de [PiperVitsModelManager.models]):
     *   `piper-preview-<idDoPacote>.mp3`.
     * - Pocket e ids desconhecidos: null.
     * [idioma] só altera o nome dos clipes Supertonic multilíngues.
     */
    fun previewAssetName(vozId: String, idioma: String = IDIOMA_PREVIA_SUPERTONIC): String? {
        if (regexVozSupertonicV3.matches(vozId)) {
            val estilo = vozId.removePrefix("supertonic-v3-").removeSuffix("-pt")
            return "supertonic-v3-preview-$estilo-${idiomaPreviaSupertonic(vozId, idioma)}.mp3"
        }
        if (regexVozSupertonic.matches(vozId)) {
            val estilo = vozId.removePrefix("supertonic-").removeSuffix("-pt")
            return "supertonic-preview-$estilo-${idiomaPreviaSupertonic(vozId, idioma)}.mp3"
        }
        if (com.jonjonesbr.audiobookgen.tts.ParadeeVozes.ehParadee(vozId)) {
            return "kokoro-preview-${vozId.removePrefix("kokoro-")}.mp3"
        }
        if (com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.ehTinyVoca(vozId)) {
            return "tinyvoca-preview-${vozId.removePrefix("tinyvoca-")}.mp3"
        }
        if (com.jonjonesbr.audiobookgen.tts.KittenVozes.ehKitten(vozId)) {
            return "kitten-preview-${vozId.removePrefix("kitten-")}.mp3"
        }
        if (com.jonjonesbr.audiobookgen.tts.ZonosVozes.ehZonos(vozId)) {
            return "zonos-preview-${vozId.removePrefix("zonos3-")}.mp3"
        }
        if (PokkaVozes.ehPokka(vozId)) {
            return "pokka-preview-${vozId.removePrefix("pokka-")}.mp3"
        }
        if (vozId == ID_VOZ_MMS_PT) return "mms-preview-main-pt.mp3"
        val pacote = vozId.substringBefore("::", missingDelimiterValue = "")
        if (pacote.isNotEmpty() &&
            com.jonjonesbr.audiobookgen.tts.PiperVitsModelManager.models.any { it.id == pacote }
        ) {
            return "piper-preview-$pacote.mp3"
        }
        return null
    }

    private const val ID_VOZ_MMS_PT = "mms-por::main-pt"

    /**
     * Decide se o ▶ toca primeiro o clipe embarcado (`assets/previas/`) em vez de sintetizar.
     * Sem asset para a voz (Pocket, desconhecidos) = false. Kokoro e MMS-por sempre tocam o clipe
     * primeiro (já era o comportamento). Supertonic, Piper, Tiny-Voca, ZONOS3-Mini e Pokka só tocam o clipe
     * quando o pacote ainda não está baixado: com pacote pronto, a síntese local preserva ritmo e texto do usuário.
     */
    fun usarClipeEmbarcadoPrimeiro(vozId: String, pacotePronto: Boolean): Boolean {
        if (previewAssetName(vozId) == null) return false
        if (vozId.startsWith("kokoro-") || vozId.startsWith("mms-por::")) return true
        return !pacotePronto
    }

    private val regexVozSupertonic = Regex("supertonic-[fm][1-5](-pt)?")
    private val regexVozSupertonicV3 = Regex("supertonic-v3-[fm][1-5](-pt)?")

    /** Estilos multilíngues (sem sufixo -pt) que têm clipe em cada idioma de [IDIOMAS_PREVIA_SUPERTONIC]. */
    private val ESTILOS_SUPERTONIC_MULTILINGUES = setOf("f1", "m1")

    private val IDIOMAS_PREVIA_SUPERTONIC = setOf("pt", "es", "en")

    /**
     * Idioma efetivo do clipe Supertonic de [vozId] para o [idioma] pedido (código ou tag, ex.:
     * "es" ou "pt-BR"). Só os estilos multilíngues variam por idioma; os `-pt` ficam em pt.
     * Idioma não suportado cai em [IDIOMA_PREVIA_SUPERTONIC].
     */
    fun idiomaPreviaSupertonic(vozId: String, idioma: String): String {
        val multilingue = !vozId.endsWith("-pt") &&
            vozId.removePrefix("supertonic-v3-").removePrefix("supertonic-") in ESTILOS_SUPERTONIC_MULTILINGUES
        val codigo = idioma.lowercase().substringBefore('-').substringBefore('_')
        return if (multilingue && codigo in IDIOMAS_PREVIA_SUPERTONIC) codigo else IDIOMA_PREVIA_SUPERTONIC
    }

    private const val IDIOMA_PREVIA_SUPERTONIC = "pt"

    /**
     * Frase de teste no idioma da própria voz — usada no preview (▶) em vez de um texto em
     * inglês fixo, que soava estranho em vozes não-inglesas (ex.: o preview do Supertonic
     * multilíngue detectava "en" pelo texto e testava um idioma diferente do usado de fato
     * na leitura guiada, que é majoritariamente PT).
     */
    fun previewSampleText(voice: VoiceOption): String = when {
        voice.language.startsWith("pt") -> PREVIEW_TEXT_PT
        voice.language.startsWith("es") -> PREVIEW_TEXT_ES
        voice.language.startsWith("fr") -> PREVIEW_TEXT_FR
        voice.language.startsWith("de") -> PREVIEW_TEXT_DE
        voice.language.startsWith("it") -> PREVIEW_TEXT_IT
        voice.language.startsWith("ko") -> PREVIEW_TEXT_KO
        voice.language.startsWith("en") -> PREVIEW_TEXT_EN
        // "multilingual" (Gemini, Edge *MultilingualNeural, Supertonic F1/M1/genéricas):
        // usa PT como padrão — é o idioma predominante na leitura guiada deste app.
        else -> PREVIEW_TEXT_PT
    }
}


/** Acima disso, uma leitura do catálogo que espera a reidratação deixa rastro no arquivo de erro. */
private const val LIMITE_ESPERA_REIDRATACAO_MS = 300L

/** Regra pura: registra se a espera passou de 300 ms ou se estourou o tempo máximo. */
internal fun deveRegistrarEspera(esperaMs: Long, estourou: Boolean): Boolean =
    estourou || esperaMs > LIMITE_ESPERA_REIDRATACAO_MS

private fun tamanhoDiretorioEmBytes(diretorio: java.io.File): Long {
    if (!diretorio.exists()) return 0L
    return diretorio.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
