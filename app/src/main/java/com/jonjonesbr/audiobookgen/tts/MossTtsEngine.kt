package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import java.io.File

/** Adaptador da leitura guiada para as vozes Moss; a inferência nativa roda só no processo :moss. */
class MossTtsEngine(private val context: Context) {
    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "Moss TTS",
            eventoDiagnostico = "moss.chamada",
            mensagemProcessoEncerrado = MossProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
        ),
    )

    fun ultimoErro(): String? = motor.ultimoErro()

    suspend fun synthesize(texto: String, voiceId: String, outputFile: File): Result<File> =
        motor.synthesize(
            texto = texto,
            voiceId = voiceId,
            outputFile = outputFile,
            validar = { validar(voiceId) },
            chamarProcesso = { MossProcessClient.synthesize(context, texto, voiceId, outputFile) },
        )

    private fun validar(voiceId: String): String? = when {
        !MossVozes.aceita(voiceId) ->
            context.getString(R.string.erro_motor_voz_nao_reconhecida, "Moss", voiceId)
        !MossModelManager.isProntoParaVoz(context, voiceId) ->
            context.getString(R.string.erro_motor_baixe_em_downloads, "Moss")
        else -> null
    }

    private companion object {
        const val TAG = "MossTtsEngine"
    }
}
