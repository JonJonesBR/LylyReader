package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import java.io.File

/** Adaptador da leitura guiada para as vozes NeuTTS Mini 1; a inferência roda no processo `:neutts`. */
class NeuTtsTtsEngine(private val context: Context) {
    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "NeuTTS",
            eventoDiagnostico = "neutts.chamada",
            mensagemProcessoEncerrado = NeuTtsProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            aoSilencio = { outputFile -> NeuTtsWordMarks.sidecarDe(outputFile).delete() },
        ),
    )

    fun ultimoErro(): String? = motor.ultimoErro()

    suspend fun synthesize(texto: String, voiceId: String, outputFile: File): Result<File> =
        motor.synthesize(
            texto = texto,
            voiceId = voiceId,
            outputFile = outputFile,
            validar = { validar(voiceId) },
            chamarProcesso = { NeuTtsProcessClient.synthesize(context, texto, voiceId, outputFile) },
        )

    private fun validar(voiceId: String): String? = when {
        NeuTtsVozes.spec(voiceId) == null && !NeuTtsCustomVoices.isCustom(voiceId) ->
            context.getString(R.string.erro_motor_voz_nao_reconhecida, "NeuTTS", voiceId)
        !NeuTtsModelManager.isProntoParaVoz(context, voiceId) ->
            context.getString(R.string.erro_motor_baixe_em_downloads, "NeuTTS Mini 1")
        else -> null
    }

    private companion object {
        const val TAG = "NeuTtsTtsEngine"
    }
}
