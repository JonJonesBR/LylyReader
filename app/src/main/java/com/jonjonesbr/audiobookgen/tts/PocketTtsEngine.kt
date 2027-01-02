package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Guided-reading adapter; native inference runs only inside the isolated :pocket service. */
class PocketTtsEngine(private val context: Context) {
    @Volatile private var lastError: String? = null

    fun ultimoErro(): String? = lastError

    suspend fun synthesize(
        texto: String, voiceId: String, output: File, ajustes: AjustesSintese? = null
    ): Result<File> =
        withContext(Dispatchers.IO) {
            // Reticências e pontuação repetida viram pontuação que o modelo lê (antes saía um som sem sentido).
            val text = TextoPocket.normalizar(texto)
            // Sem nenhuma letra/dígito (ex.: "***") o Pocket leria os símbolos: entrega um silêncio curto.
            if (text.none { it.isLetterOrDigit() }) {
                output.parentFile?.mkdirs()
                output.writeBytes(SilentWav.bytes(SILENCE_MS))
                lastError = null
                return@withContext Result.success(output)
            }
            val spec = PocketTtsModelManager.specForVoice(voiceId)
                ?: return@withContext failure(
                    context.getString(R.string.erro_motor_voz_nao_reconhecida, "Pocket", voiceId)
                )
            if (!PocketTtsModelManager.isReady(context, spec.id)) {
                return@withContext failure(
                    context.getString(R.string.erro_motor_pocket_baixe, spec.languageTag)
                )
            }
            if (PocketCustomVoices.isCustom(voiceId)) {
                if (PocketCustomVoices.file(context, voiceId) == null) {
                    return@withContext failure(context.getString(R.string.erro_motor_voz_clonada_ausente))
                }
                if (!PocketEncoderManager.isInstalled(context, spec.languageTag)) {
                    return@withContext failure(context.getString(R.string.erro_motor_clonagem_preparar))
                }
            }
            val inicioNs = System.nanoTime()
            val error = PocketProcessClient.synthesize(context, text, voiceId, output, ajustes)
            DiagnosticoSintese.registrar(
                context, "pocket.chamada",
                "voz" to voiceId, "chars" to text.length, "ms" to (System.nanoTime() - inicioNs) / NS_POR_MS,
                "bytes" to output.length(), "erro" to error, "texto" to text
            )
            if (error != null) failure(error) else {
                lastError = null
                Result.success(output)
            }
        }

    private fun failure(message: String): Result<File> {
        lastError = message
        Log.e(TAG, "Pocket TTS synthesis failed: $message")
        return Result.failure(IllegalStateException(message))
    }

    private companion object {
        const val TAG = "PocketTtsEngine"
        const val SILENCE_MS = 400
        const val NS_POR_MS = 1_000_000L
    }
}
