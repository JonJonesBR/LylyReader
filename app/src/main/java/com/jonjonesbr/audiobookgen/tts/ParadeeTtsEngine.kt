package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import java.io.File

/** Adaptador da leitura guiada para as vozes Paradee; a inferência nativa roda só no processo :paradee. */
class ParadeeTtsEngine(private val context: Context) {
    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "Paradee TTS",
            eventoDiagnostico = "paradee.chamada",
            mensagemProcessoEncerrado = ParadeeProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
        ),
    )

    fun ultimoErro(): String? = motor.ultimoErro()

    suspend fun synthesize(texto: String, voiceId: String, outputFile: File, ritmo: Int? = null): Result<File> =
        motor.synthesize(
            texto = texto,
            voiceId = voiceId,
            outputFile = outputFile,
            validar = { validar(voiceId) },
            chamarProcesso = {
                // Mesma escala do Kokoro: o ritmo em % (100 = normal) vira multiplicador de velocidade.
                val speed = (ritmo ?: AppPrefs(context).ritmo) / MotorIsoladoTtsEngine.RITMO_PORCENTO_BASE
                ParadeeProcessClient.synthesize(context, texto, voiceId, outputFile, speed)
            },
        )

    private fun validar(voiceId: String): String? {
        val spec = ParadeeVozes.spec(voiceId)
        return when {
            spec == null ->
                context.getString(R.string.erro_motor_voz_nao_reconhecida, "Paradee", voiceId)
            !ParadeeModelManager.isReady(context, spec.pacoteId) ->
                context.getString(R.string.erro_motor_baixe_em_downloads, "Paradee")
            else -> null
        }
    }

    private companion object {
        const val TAG = "ParadeeTtsEngine"
    }
}
