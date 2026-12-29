package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.util.PacoteVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption

/** Registra e remove vozes NeuTTS Mini 1 clonadas do catálogo local. */
object NeuTtsCustomVoiceCatalog {
    fun registrarTodas(context: Context) {
        val voices = NeuTtsCustomVoices.list(context)
        VoiceCatalog.pacotesRegistrados()
            .filter { NeuTtsCustomVoices.isCustom(it.id) && voices.none { voice -> voice.id == it.id } }
            .forEach { VoiceCatalog.removerPacoteLocal(it.id) }
        voices.forEach { voice ->
            VoiceCatalog.registrarPacoteLocal(
                PacoteVozes(
                    id = voice.id,
                    engine = MotorTts.NEUTTS.id,
                    nomeExibicao = voice.name,
                    tamanhoDownloadMb = if (NeuTtsModelManager.isModeloBasePronto(context)) 0 else
                        NeuTtsVozes.TAMANHO_PACOTE_MB,
                    vozes = listOf(
                        VoiceOption(
                            id = voice.id,
                            name = voice.name,
                            language = voice.languageTag,
                            isMale = false,
                            engine = MotorTts.NEUTTS.id,
                            description = "Voz clonada · NeuTTS Mini 1 · perfil salvo só neste aparelho",
                            generoConhecido = false,
                        )
                    ),
                    isPronto = { ctx ->
                        NeuTtsCustomVoices.file(ctx, voice.id) != null && NeuTtsModelManager.isModeloBasePronto(ctx)
                    },
                    tamanhoOcupadoBytes = { ctx -> NeuTtsCustomVoices.file(ctx, voice.id)?.length() ?: 0L },
                    download = { ctx, progresso ->
                        val total = NeuTtsVozes.bytesEstimadosPacote
                        NeuTtsModelManager.download(ctx) { fracao ->
                            progresso("Baixando NeuTTS Mini 1", fracao, (fracao * total).toLong(), total)
                        }
                    },
                    delete = { ctx ->
                        NeuTtsCustomVoices.remove(ctx, voice.id)
                        VoiceCatalog.removerPacoteLocal(voice.id)
                    }
                )
            )
        }
    }
}
