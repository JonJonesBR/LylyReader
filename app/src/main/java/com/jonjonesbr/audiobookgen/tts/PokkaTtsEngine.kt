package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import java.io.File

/** Adaptador da leitura guiada para as vozes Pokka; a inferência nativa roda só no processo :pokka. */
class PokkaTtsEngine internal constructor(
    private val context: Context,
    private val validarOverride: ((String) -> String?)? = null,
    private val sintetizarNoProcesso: suspend (Context, String, String, File) -> String? =
        PokkaProcessClient::synthesize,
    esperaRetentativaMs: Long = MotorIsoladoTtsEngine.ESPERA_RETENTATIVA_PADRAO_MS,
) {
    constructor(context: Context) : this(context, null)

    private val motor = MotorIsoladoTtsEngine(
        context,
        ConfigMotorIsolado(
            tag = TAG,
            nomeLog = "Pokka TTS",
            eventoDiagnostico = "pokka.chamada",
            mensagemProcessoEncerrado = PokkaProcessClient.MENSAGEM_PROCESSO_ENCERRADO,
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
        PokkaVozes.spec(voiceId) == null ->
            context.getString(R.string.erro_motor_voz_nao_reconhecida, "Pokka", voiceId)
        !PokkaModelManager.isProntoParaVoz(context, voiceId) ->
            context.getString(R.string.erro_motor_baixe_em_downloads, "Pokka")
        else -> null
    }

    private companion object {
        const val TAG = "PokkaTtsEngine"
    }
}
