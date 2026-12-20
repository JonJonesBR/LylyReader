package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.util.PacoteVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption

/**
 * Expõe os estilos importados do Supertonic 3 ([SupertonicCustomStyles]) no [VoiceCatalog],
 * seguindo o mesmo padrão de [PocketCustomVoiceCatalog].
 */
object SupertonicCustomStyleCatalog {
    private const val SUPERTONIC_V3_MB = 400

    /** (Re)registra todos os estilos importados; chamar ao abrir o app e após importar/apagar. */
    fun registrarTodas(context: Context) {
        val estilos = SupertonicCustomStyles.list(context)
        VoiceCatalog.pacotesRegistrados()
            .filter { SupertonicCustomStyles.isCustom(it.id) && estilos.none { e -> e.id == it.id } }
            .forEach { VoiceCatalog.removerPacoteLocal(it.id) }
        // Remove antes de registrar para que renomeações atualizem PacoteVozes e VoiceOption.
        estilos.forEach { estilo ->
            VoiceCatalog.removerPacoteLocal(estilo.id)
            VoiceCatalog.registrarPacoteLocal(pacote(context, estilo))
        }
    }

    private fun pacote(context: Context, estilo: SupertonicCustomStyles.Style): PacoteVozes {
        val faltaV3 = !SupertonicAssetManager.isV3Ready(context)
        return PacoteVozes(
            id = estilo.id,
            engine = "onnx",
            nomeExibicao = estilo.name,
            tamanhoDownloadMb = if (faltaV3) SUPERTONIC_V3_MB else 0,
            vozes = listOf(
                VoiceOption(
                    id = estilo.id,
                    name = estilo.name,
                    language = estilo.languageTag,
                    isMale = estilo.isMale,
                    engine = "onnx",
                    description = "Estilo importado · Supertonic 3"
                )
            ),
            isPronto = { ctx ->
                SupertonicAssetManager.isV3Ready(ctx) && SupertonicCustomStyles.file(ctx, estilo.id) != null
            },
            tamanhoOcupadoBytes = { ctx -> SupertonicCustomStyles.file(ctx, estilo.id)?.length() ?: 0L },
            download = { ctx, progresso ->
                if (!SupertonicAssetManager.isV3Ready(ctx)) {
                    SupertonicAssetManager.downloadV3(ctx, progresso)
                }
            },
            delete = { ctx ->
                val limpo = SupertonicCustomStyles.remove(ctx, estilo.id)
                VoiceCatalog.removerPacoteLocal(estilo.id)
                if (!limpo) Log.w("SupertonicStyleCatalog", "Resíduo mantido ao remover ${estilo.id}")
            }
        )
    }
}
