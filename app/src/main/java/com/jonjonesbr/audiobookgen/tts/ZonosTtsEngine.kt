package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import java.io.File

/** Adaptador da leitura guiada para as vozes ZONOS3-Mini; a inferência nativa roda só no processo :zonos. */
class ZonosTtsEngine internal constructor(
    private val context: Context,
    private val validarOverride: ((String) -> String?)? = null,
    private val sintetizarNoProcesso: suspend (Context, String, String, File) -> String? =
        ZonosProcessClient::synthesize,
    esperaRetentativaMs: Long = MotorIsoladoTtsEngine.ESPERA_RETENTATIVA_PADRAO_MS,
) {
    constructor(context: Context) : this(context, null)

    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "ZONOS3-Mini TTS",
            eventoDiagnostico = "zonos.chamada",
            mensagemProcessoEncerrado = ZonosProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            esperaRetentativaMs = esperaRetentativaMs,
        ),
    )

    fun ultimoErro(): String? = motor.ultimoErro()

    suspend fun synthesize(texto: String, voiceId: String, outputFile: File): Result<File> =
        motor.synthesize(
            texto = texto,
            voiceId = voiceId,
            outputFile = outputFile,
            validar = { if (validarOverride != null) validarOverride(voiceId) else validar(voiceId) },
            chamarProcesso = { sintetizarNoProcesso(context, texto, voiceId, outputFile) },
        )

    private fun validar(voiceId: String): String? = when {
        !ZonosCompatibilidade.suportado -> context.getString(R.string.zonos_incompativel)
        ZonosVozes.spec(voiceId) == null ->
            context.getString(R.string.erro_motor_voz_nao_reconhecida, "ZONOS3-Mini", voiceId)
        !ZonosModelManager.isReady(context) ->
            context.getString(R.string.erro_motor_baixe_em_downloads, "ZONOS3-Mini")
        else -> null
    }

    private companion object {
        const val TAG = "ZonosTtsEngine"
    }
}
