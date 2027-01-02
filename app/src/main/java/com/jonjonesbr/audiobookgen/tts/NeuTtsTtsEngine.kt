package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Adaptador da leitura guiada para as vozes NeuTTS Mini 1; a inferência roda no processo `:neutts`. */
class NeuTtsTtsEngine(private val context: Context) {
    @Volatile private var lastError: String? = null

    fun ultimoErro(): String? = lastError

    @Suppress("ReturnCount")
    suspend fun synthesize(texto: String, voiceId: String, outputFile: File): Result<File> =
        withContext(Dispatchers.IO) {
            if (textoSemFala(texto)) {
                outputFile.parentFile?.mkdirs()
                outputFile.writeBytes(SilentWav.bytes(SILENCE_MS))
                NeuTtsWordMarks.sidecarDe(outputFile).delete()
                lastError = null
                return@withContext Result.success(outputFile)
            }
            if (NeuTtsVozes.spec(voiceId) == null && !NeuTtsCustomVoices.isCustom(voiceId)) {
                return@withContext failure(
                    context.getString(R.string.erro_motor_voz_nao_reconhecida, "NeuTTS", voiceId)
                )
            }
            if (!NeuTtsModelManager.isProntoParaVoz(context, voiceId)) {
                return@withContext failure(
                    context.getString(R.string.erro_motor_baixe_em_downloads, "NeuTTS Mini 1")
                )
            }
            executarComRetentativa(texto, voiceId, outputFile)
        }

    private suspend fun executarComRetentativa(texto: String, voiceId: String, outputFile: File): Result<File> {
        var error: String? = null
        for (tentativa in 1..MAX_TENTATIVAS) {
            val inicioNs = System.nanoTime()
            error = NeuTtsProcessClient.synthesize(context, texto, voiceId, outputFile)
            DiagnosticoSintese.registrar(
                context, "neutts.chamada",
                "voz" to voiceId, "chars" to texto.length, "ms" to (System.nanoTime() - inicioNs) / NS_POR_MS,
                "bytes" to outputFile.length(), "erro" to error, "tentativa" to tentativa, "texto" to texto,
            )
            if (error != NeuTtsProcessClient.MENSAGEM_PROCESSO_ENCERRADO) break
            if (tentativa < MAX_TENTATIVAS) delay(ESPERA_RETENTATIVA_MS)
        }
        return if (error != null) {
            failure(error)
        } else {
            lastError = null
            Result.success(outputFile)
        }
    }

    private fun failure(message: String): Result<File> {
        lastError = message
        Log.e(TAG, "NeuTTS synthesis failed: $message")
        return Result.failure(IllegalStateException(message))
    }

    private companion object {
        const val TAG = "NeuTtsTtsEngine"
        const val SILENCE_MS = 400
        const val NS_POR_MS = 1_000_000L
        const val MAX_TENTATIVAS = 2
        const val ESPERA_RETENTATIVA_MS = 1_000L
    }
}
