package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import java.io.File

/** Adaptador da leitura guiada para as vozes Phonon; a inferência nativa roda só no processo :phonon. */
class PhononTtsEngine internal constructor(
    private val context: Context,
    private val validarOverride: ((String) -> String?)? = null,
    private val sintetizarNoProcesso: suspend (Context, String, String, File) -> String? =
        PhononProcessClient::synthesize,
    esperaRetentativaMs: Long = MotorIsoladoTtsEngine.ESPERA_RETENTATIVA_PADRAO_MS,
) {
    constructor(context: Context) : this(context, null)

    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "Phonon TTS",
            eventoDiagnostico = "phonon.chamada",
            mensagemProcessoEncerrado = PhononProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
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
        PhononVozes.spec(voiceId) == null ->
            context.getString(R.string.erro_motor_voz_nao_reconhecida, "Phonon", voiceId)
        !PhononModelManager.isProntoParaVoz(context, voiceId) ->
            context.getString(R.string.erro_motor_baixe_em_downloads, "Phonon")
        else -> null
    }

    private companion object {
        const val TAG = "PhononTtsEngine"
    }
}
