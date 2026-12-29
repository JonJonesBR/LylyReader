package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.util.PacoteVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption

/** Registra e remove vozes MOSS clonadas do catálogo local. */
object MossCustomVoiceCatalog {
    fun registrarTodas(context: Context) {
        val voices = MossCustomVoices.list(context)
        VoiceCatalog.pacotesRegistrados()
            .filter { MossCustomVoices.isCustom(it.id) && voices.none { voice -> voice.id == it.id } }
            .forEach { VoiceCatalog.removerPacoteLocal(it.id) }
        voices.forEach { voice ->
            VoiceCatalog.registrarPacoteLocal(
                PacoteVozes(
                    id = voice.id,
                    engine = "moss",
                    nomeExibicao = voice.name,
                    tamanhoDownloadMb = if (MossModelManager.isReady(context)) 0 else
                        (MossModelManager.bytesDoPacote / 1_000_000L).toInt().coerceAtLeast(1),
                    vozes = listOf(
                        VoiceOption(
                            voice.id, voice.name, "pt-BR", false, "moss",
                            description = "Voz clonada · MOSS TTS · referência salva só neste aparelho",
                            generoConhecido = false
                        )
                    ),
                    isPronto = { ctx -> MossCustomVoices.file(ctx, voice.id) != null && MossModelManager.isReady(ctx) },
                    tamanhoOcupadoBytes = { ctx -> MossCustomVoices.file(ctx, voice.id)?.length() ?: 0L },
                    download = { ctx, progresso ->
                        val total = MossModelManager.bytesDoPacote
                        MossModelManager.download(ctx) { fracao ->
                            progresso("Baixando MOSS Nano", fracao, (fracao * total).toLong(), total)
                        }
                    },
                    delete = { ctx ->
                        MossCustomVoices.remove(ctx, voice.id)
                        VoiceCatalog.removerPacoteLocal(voice.id)
                    }
                )
            )
        }
    }
}
