package com.jonjonesbr.audiobookgen.util

import com.jonjonesbr.audiobookgen.tts.KittenModelManager
import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.ParadeeModelManager
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononModelManager
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PokkaModelManager
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import com.jonjonesbr.audiobookgen.tts.TinyVocaModelManager
import com.jonjonesbr.audiobookgen.tts.TinyVocaVozes
import java.io.File

private fun vozesTinyVoca(pacoteId: String, rotulo: String): List<VoiceOption> =
    TinyVocaVozes.todas.filter { it.pacoteId == pacoteId }.map { spec ->
        VoiceOption(
            spec.voiceId, spec.nomePtBr, "pt-BR", spec.indiceVoz != 0, "kokoro",
            description = "Voz Tiny-Voca $rotulo (leve e rápida, offline) · Português do Brasil"
        )
    }

private fun vozesKitten(pacoteId: String): List<VoiceOption> =
    KittenVozes.todas.filter { it.pacoteId == pacoteId }.map { spec ->
        val idiomaNome = when (spec.idiomaTag) {
            "pt-BR" -> "Português do Brasil"
            "en-US" -> "Inglês (EUA)"
            else -> "Espanhol"
        }
        val perfil = if (spec.familia == "Pico") "ultraleve e rápida, offline" else "equilibrada, offline"
        VoiceOption(
            spec.voiceId, spec.nomeExibicao, spec.idiomaTag, spec.masculina, "kokoro",
            description = "Voz KittenTTS 2 ${spec.familia} ($perfil) · $idiomaNome"
        )
    }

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

internal fun pacotePhonon(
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

internal fun pacotePokka(pacoteId: String, nomeExibicao: String, tamanhoDownloadMb: Int): PacoteVozes {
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

internal fun pacoteParadee(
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
        isPronto = { ctx -> ParadeeModelManager.isReady(ctx, id) },
        tamanhoOcupadoBytes = { ctx -> ParadeeModelManager.tamanhoOcupado(ctx, id) },
        download = { ctx, progresso ->
            val total = ParadeeVozes.bytesDoPacote(id)
            ParadeeModelManager.download(ctx, id) { fracao ->
                progresso(rotuloDownload, fracao, (fracao * total).toLong(), total)
            }
        },
        delete = { ctx -> ParadeeModelManager.delete(ctx, id) },
        idiomas = idiomas,
    )
}

internal fun pacoteTinyVoca(pacoteId: String, rotulo: String): PacoteVozes {
    val rotuloDownload = "Baixando Tiny-Voca $rotulo"
    return PacoteVozes(
        id = pacoteId,
        engine = "kokoro",
        nomeExibicao = "Tiny-Voca $rotulo · Português do Brasil",
        tamanhoDownloadMb = TinyVocaVozes.TAMANHO_DOWNLOAD_MB,
        vozes = vozesTinyVoca(pacoteId, rotulo),
        isPronto = { ctx -> TinyVocaModelManager.isReady(ctx, pacoteId) },
        tamanhoOcupadoBytes = { ctx -> TinyVocaModelManager.tamanhoOcupado(ctx, pacoteId) },
        download = { ctx, progresso ->
            val total = TinyVocaVozes.bytesDoPacote(pacoteId)
            TinyVocaModelManager.download(ctx, pacoteId) { fracao ->
                progresso(rotuloDownload, fracao, (fracao * total).toLong(), total)
            }
        },
        delete = { ctx -> TinyVocaModelManager.delete(ctx, pacoteId) },
        idiomas = listOf("pt-BR"),
    )
}

internal fun pacoteKitten(pacote: KittenVozes.Pacote): PacoteVozes {
    val rotulo = when (pacote.id) {
        KittenVozes.PACOTE_PICO_PT -> "KittenTTS 2 Pico · Português do Brasil"
        KittenVozes.PACOTE_PICO_EN -> "KittenTTS 2 Pico · Inglês (EUA)"
        KittenVozes.PACOTE_PICO_ES -> "KittenTTS 2 Pico · Espanhol"
        KittenVozes.PACOTE_NANO_PT -> "KittenTTS 2 Nano · Português do Brasil"
        KittenVozes.PACOTE_NANO_EN -> "KittenTTS 2 Nano · Inglês (EUA)"
        KittenVozes.PACOTE_NANO_ES -> "KittenTTS 2 Nano · Espanhol"
        else -> "KittenTTS 2 · ${pacote.id}"
    }
    val idiomasPacote = when {
        pacote.id.endsWith("-pt") -> listOf("pt-BR")
        pacote.id.endsWith("-en") -> listOf("en-US")
        pacote.id.endsWith("-es") -> listOf("es-ES")
        else -> listOf("pt-BR", "en-US", "es-ES")
    }
    return PacoteVozes(
        id = pacote.id,
        engine = "kokoro",
        nomeExibicao = rotulo,
        tamanhoDownloadMb = pacote.tamanhoDownloadMb,
        vozes = vozesKitten(pacote.id),
        isPronto = { ctx -> KittenModelManager.isReady(ctx, pacote.id) },
        tamanhoOcupadoBytes = { ctx -> KittenModelManager.tamanhoOcupado(ctx, pacote.id) },
        download = { ctx, progresso ->
            val total = pacote.bytesEstimados
            KittenModelManager.download(ctx, pacote.id) { fracao ->
                progresso("Baixando $rotulo", fracao, (fracao * total).toLong(), total)
            }
        },
        delete = { ctx -> KittenModelManager.delete(ctx, pacote.id) },
        idiomas = idiomasPacote,
    )
}

internal fun tamanhoDiretorioEmBytes(diretorio: File): Long {
    if (!diretorio.exists()) return 0L
    return diretorio.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
