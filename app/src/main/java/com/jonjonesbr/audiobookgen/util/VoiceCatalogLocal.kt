package com.jonjonesbr.audiobookgen.util

import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.MmsPtModelManager
import com.jonjonesbr.audiobookgen.tts.MossModelManager
import com.jonjonesbr.audiobookgen.tts.MossVozes
import com.jonjonesbr.audiobookgen.tts.NeuTtsModelManager
import com.jonjonesbr.audiobookgen.tts.NeuTtsVozes
import com.jonjonesbr.audiobookgen.tts.OnnxModelManager
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PiperVitsModelManager
import com.jonjonesbr.audiobookgen.tts.PocketTtsModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes
import com.jonjonesbr.audiobookgen.tts.ZonosCompatibilidade
import com.jonjonesbr.audiobookgen.tts.ZonosModelManager
import com.jonjonesbr.audiobookgen.tts.ZonosVozes
import java.io.File

/** Definições dos pacotes de download locais (1 download → N vozes) do [VoiceCatalog]. */
internal object VoiceCatalogLocal {
    private const val SUPERTONIC_STYLES_PER_GENDER = 5
    private const val BYTES_POR_MB_DECIMAL = 1_000_000L

    private val supertonicNomesFem = listOf("Clara", "Helena", "Marina", "Beatriz", "Isabela")
    private val supertonicNomesMasc = listOf("Lucas", "Pedro", "Gabriel", "Mateus", "Daniel")
    private val supertonicV3NomesFem = listOf("Letícia", "Amanda", "Fernanda", "Bianca", "Renata")
    private val supertonicV3NomesMasc = listOf("Thiago", "Rodrigo", "Leonardo", "Vinícius", "Eduardo")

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

    private val mmsPtVoices = listOf(
        VoiceOption(
            "mms-por::main-pt", "Vera", "pt-BR", false, "kokoro",
            description = "Voz MMS-TTS (Meta, Sherpa-ONNX local) · Português · CC-BY-NC 4.0"
        )
    )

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

    private val zonosVoices: List<VoiceOption> = ZonosVozes.todas.map { v ->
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

    private val mossVoices4: List<VoiceOption> = MossVozes.vozes4.map { v ->
        VoiceOption(
            v.voiceId, v.nome, "pt-BR", !v.feminina, "moss",
            description = "MOSS Nano · Português do Brasil · offline · clonagem de voz"
        )
    }

    private val mossVoicesIasmin: List<VoiceOption> = MossVozes.vozesIasmin.map { v ->
        VoiceOption(
            v.voiceId, v.nome, "pt-BR", !v.feminina, "moss",
            description = "MOSS Nano · fine-tune PT-BR Iasmin · offline"
        )
    }

    private val neuTtsVoices: List<VoiceOption> = NeuTtsVozes.todas.map { v ->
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

    /** Lista inicial de pacotes offline embutidos no catálogo. */
    fun pacotesPadrao(): List<PacoteVozes> =
        pacotesNeurais() +
            pacotesSupertonic() +
            pacotesLeves() +
            KittenVozes.pacotes.map(::pacoteKitten) +
            pacoteMmsPt() +
            pacotesPocket() +
            PiperVitsModelManager.pacotes()

    @Suppress("MagicNumber") // Tamanhos de download em MB de cada pacote do catálogo.
    private fun pacotesNeurais(): List<PacoteVozes> = listOf(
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
        pacotePokka(PokkaVozes.PACOTE_MINI, "Pokka Mini · Português, English e Español", 157),
        pacotePokka(PokkaVozes.PACOTE_421M, "Pokka 421M · Português, English e Español", 492),
        pacoteZonos(),
        pacoteNeuTts(),
        pacoteMoss(MossVozes.PACOTE_ID, "MOSS Nano · 4 vozes PT-BR", mossVoices4),
        pacoteMoss(MossVozes.PACOTE_IASMIN, "MOSS Nano · Iasmin PT-BR", mossVoicesIasmin),
    )

    @Suppress("MagicNumber")
    private fun pacoteZonos(): PacoteVozes = PacoteVozes(
        id = ZonosVozes.PACOTE_ID,
        engine = "zonos",
        nomeExibicao = "ZONOS3-Mini · Português, English e Español",
        tamanhoDownloadMb = 1115,
        vozes = zonosVoices,
        isPronto = { ctx -> ZonosModelManager.isReady(ctx) },
        tamanhoOcupadoBytes = { ctx -> ZonosModelManager.tamanhoOcupado(ctx) },
        download = { ctx, progresso ->
            val total = ZonosModelManager.bytesDoPacote
            ZonosModelManager.download(ctx) { fracao ->
                progresso("Baixando ZONOS3-Mini", fracao, (fracao * total).toLong(), total)
            }
        },
        delete = { ctx -> ZonosModelManager.delete(ctx) },
        idiomas = listOf("pt", "en", "es"),
        compativel = { ZonosCompatibilidade.suportado },
    )

    private fun pacoteNeuTts(): PacoteVozes = PacoteVozes(
        id = NeuTtsVozes.PACOTE_ID,
        engine = "neutts",
        nomeExibicao = "NeuTTS Mini 1 · Português, English e Español",
        tamanhoDownloadMb = NeuTtsVozes.TAMANHO_PACOTE_MB,
        vozes = neuTtsVoices,
        isPronto = { ctx -> NeuTtsModelManager.isReady(ctx) },
        tamanhoOcupadoBytes = { ctx -> NeuTtsModelManager.tamanhoOcupado(ctx) },
        download = { ctx, progresso ->
            val total = NeuTtsVozes.bytesEstimadosPacote
            NeuTtsModelManager.download(ctx) { fracao ->
                progresso("Baixando NeuTTS Mini 1", fracao, (fracao * total).toLong(), total)
            }
        },
        delete = { ctx -> NeuTtsModelManager.delete(ctx) },
        idiomas = listOf("pt", "en", "es"),
    )

    @Suppress("MagicNumber")
    private fun pacotesSupertonic(): List<PacoteVozes> = listOf(
        PacoteVozes(
            id = "supertonic-m1",
            engine = "onnx",
            nomeExibicao = "Supertonic 2 (ONNX local)",
            tamanhoDownloadMb = 300,
            vozes = supertonicVoices,
            isPronto = { ctx -> OnnxModelManager(ctx).isModelDownloaded("supertonic-m1") },
            tamanhoOcupadoBytes = { ctx -> tamanhoDiretorioEmBytes(File(ctx.filesDir, "v2")) },
            download = { ctx, progresso -> SupertonicAssetManager.downloadV2(ctx, progresso) },
            delete = { ctx ->
                SupertonicAssetManager.deleteVersion(ctx, "v2")
                SupertonicAssetManager.copyBundledVoiceStyles(ctx, "v2")
            }
        ),
        PacoteVozes(
            id = "supertonic-v3",
            engine = "onnx",
            nomeExibicao = "Supertonic 3 (ONNX local)",
            tamanhoDownloadMb = 400,
            vozes = supertonicV3Voices,
            isPronto = { ctx -> SupertonicAssetManager.isV3Ready(ctx) },
            tamanhoOcupadoBytes = { ctx -> tamanhoDiretorioEmBytes(File(ctx.filesDir, "v3")) },
            download = { ctx, progresso -> SupertonicAssetManager.downloadV3(ctx, progresso) },
            delete = { ctx -> SupertonicAssetManager.deleteVersion(ctx, "v3") }
        ),
        PacoteVozes(
            id = "supertonic-v1",
            engine = "onnx",
            nomeExibicao = "Supertonic (inglês)",
            tamanhoDownloadMb = 255,
            vozes = emptyList(),
            isPronto = { ctx -> SupertonicAssetManager.isV1Ready(ctx) },
            tamanhoOcupadoBytes = { ctx -> tamanhoDiretorioEmBytes(File(ctx.filesDir, "v1")) },
            download = { ctx, progresso -> SupertonicAssetManager.downloadV1(ctx, progresso) },
            delete = { ctx -> SupertonicAssetManager.deleteVersion(ctx, "v1") },
            idiomas = listOf("en-US")
        ),
    )

    @Suppress("MagicNumber")
    private fun pacotesLeves(): List<PacoteVozes> = listOf(
        // Paradee (Dora e Alex): primeiro pacote do engine "kokoro", então defaultFor("kokoro") segue Dora.
        pacoteParadee(
            id = ParadeeVozes.PACOTE_ID,
            nomeExibicao = "Paradee · Português do Brasil",
            tamanhoDownloadMb = 17,
            vozes = paradeeVoices,
            idiomas = listOf("pt-BR")
        ),
        pacoteParadee(
            id = ParadeeVozes.PACOTE_ID_V13,
            nomeExibicao = "Paradee · Inglês e Espanhol",
            tamanhoDownloadMb = 9,
            vozes = paradeeV13Voices,
            idiomas = listOf("en-US", "en-GB", "es-ES")
        ),
        pacoteTinyVoca(TinyVocaVozes.PACOTE_HAPLE, "Haple"),
        pacoteTinyVoca(TinyVocaVozes.PACOTE_SEMFENCE, "SemFence"),
    )

    @Suppress("MagicNumber")
    private fun pacoteMmsPt(): List<PacoteVozes> = listOf(
        PacoteVozes(
            id = "mms-por",
            engine = "kokoro",
            nomeExibicao = "MMS-TTS Português (Sherpa-ONNX local)",
            tamanhoDownloadMb = 100,
            vozes = mmsPtVoices,
            isPronto = { ctx -> MmsPtModelManager.isReady(ctx) },
            tamanhoOcupadoBytes = { ctx -> MmsPtModelManager.tamanhoOcupado(ctx) },
            download = { ctx, progresso -> MmsPtModelManager.download(ctx, progresso) },
            delete = { ctx -> MmsPtModelManager.delete(ctx) },
            ocultoSemInstalacao = true
        )
    )

    private fun pacotesPocket(): List<PacoteVozes> = listOf(
        pacotePocket("pocket-ptbr-int8", "Pocket TTS · Português do Brasil", pocketVoices[0]),
        pacotePocket("pocket-en-int8", "Pocket TTS · English", pocketVoices[1]),
        pacotePocket("pocket-es-int8", "Pocket TTS · Español", pocketVoices[2]),
    )

    @Suppress("MagicNumber")
    private fun pacotePocket(id: String, nomeExibicao: String, voz: VoiceOption): PacoteVozes = PacoteVozes(
        id = id,
        engine = "pocket",
        nomeExibicao = nomeExibicao,
        tamanhoDownloadMb = 132,
        vozes = listOf(voz),
        isPronto = { ctx -> PocketTtsModelManager.isReady(ctx, id) },
        tamanhoOcupadoBytes = { ctx -> PocketTtsModelManager.tamanhoOcupado(ctx, id) },
        download = { ctx, progresso -> PocketTtsModelManager.download(ctx, id, progresso) },
        delete = { ctx -> PocketTtsModelManager.delete(ctx, id) }
    )

    private fun pacoteMoss(id: String, nomeExibicao: String, vozes: List<VoiceOption>): PacoteVozes {
        val total = MossModelManager.bytesDoPacote(id)
        return PacoteVozes(
            id = id,
            engine = "moss",
            nomeExibicao = nomeExibicao,
            tamanhoDownloadMb = (total / BYTES_POR_MB_DECIMAL).toInt().coerceAtLeast(1),
            vozes = vozes,
            isPronto = { ctx -> MossModelManager.isReady(ctx, id) },
            tamanhoOcupadoBytes = { ctx -> MossModelManager.tamanhoOcupado(ctx, id) },
            download = { ctx, progresso ->
                MossModelManager.download(ctx, id) { fracao ->
                    progresso("Baixando $nomeExibicao", fracao, (fracao * total).toLong(), total)
                }
            },
            delete = { ctx -> MossModelManager.delete(ctx, id) },
            idiomas = listOf("pt"),
        )
    }
}
