package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import java.io.File

/** Adaptador da leitura guiada para as vozes KittenTTS 2; a inferência nativa roda só no processo `:kitten`. */
class KittenTtsEngine(private val context: Context) {
    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "KittenTTS 2",
            eventoDiagnostico = "kitten.chamada",
            mensagemProcessoEncerrado = KittenProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
            esperaRetentativaMs = ESPERA_RETENTATIVA_MS,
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
                val speed = (ritmo ?: AppPrefs(context).ritmo) / MotorIsoladoTtsEngine.RITMO_PORCENTO_BASE
                KittenProcessClient.synthesize(context, texto, voiceId, outputFile, speed)
            },
        )

    private fun validar(voiceId: String): String? {
        val spec = KittenVozes.spec(voiceId)
        return when {
            spec == null ->
                context.getString(R.string.erro_motor_voz_nao_reconhecida, "KittenTTS 2", voiceId)
            !KittenModelManager.isReady(context, spec.pacoteId) ->
                context.getString(R.string.erro_motor_baixe_em_downloads, "KittenTTS 2")
            else -> null
        }
    }

    private companion object {
        const val TAG = "KittenTtsEngine"
        const val ESPERA_RETENTATIVA_MS = 250L
    }
}
