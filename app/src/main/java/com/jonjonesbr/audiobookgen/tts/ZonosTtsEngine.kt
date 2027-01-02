package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Adaptador da leitura guiada para as vozes ZONOS3-Mini; a inferência nativa roda só no processo :zonos. */
class ZonosTtsEngine(private val context: Context) {
    @Volatile private var lastError: String? = null

    fun ultimoErro(): String? = lastError

    suspend fun synthesize(texto: String, voiceId: String, outputFile: File): Result<File> =
        withContext(Dispatchers.IO) {
            // Sem nenhuma letra/dígito (ex.: "***") o motor leria os símbolos: entrega um silêncio curto.
            if (textoSemFala(texto)) {
                outputFile.parentFile?.mkdirs()
                outputFile.writeBytes(SilentWav.bytes(SILENCE_MS))
                lastError = null
                return@withContext Result.success(outputFile)
            }
            if (!ZonosCompatibilidade.suportado) {
                return@withContext failure(context.getString(R.string.zonos_incompativel))
            }
            if (ZonosVozes.spec(voiceId) == null) {
                return@withContext failure(
                    context.getString(R.string.erro_motor_voz_nao_reconhecida, "ZONOS3-Mini", voiceId)
                )
            }
            if (!ZonosModelManager.isReady(context)) {
                return@withContext failure(
                    context.getString(R.string.erro_motor_baixe_em_downloads, "ZONOS3-Mini")
                )
            }
            var error: String? = null
            for (tentativa in 1..MAX_TENTATIVAS) {
                val inicioNs = System.nanoTime()
                error = ZonosProcessClient.synthesize(context, texto, voiceId, outputFile)
                DiagnosticoSintese.registrar(
                    context, "zonos.chamada",
                    "voz" to voiceId, "chars" to texto.length, "ms" to (System.nanoTime() - inicioNs) / NS_POR_MS,
                    "bytes" to outputFile.length(), "erro" to error, "tentativa" to tentativa, "texto" to texto
                )
                if (error != ZonosProcessClient.MENSAGEM_PROCESSO_ENCERRADO) break
                if (tentativa < MAX_TENTATIVAS) delay(ESPERA_RETENTATIVA_MS)
            }
            if (error != null) failure(error) else {
                lastError = null
                Result.success(outputFile)
            }
        }

    private fun failure(message: String): Result<File> {
        lastError = message
        Log.e(TAG, "ZONOS3-Mini TTS synthesis failed: $message")
        return Result.failure(IllegalStateException(message))
    }

    private companion object {
        const val TAG = "ZonosTtsEngine"
        const val SILENCE_MS = 400
        const val NS_POR_MS = 1_000_000L
        const val MAX_TENTATIVAS = 2
        const val ESPERA_RETENTATIVA_MS = 1_000L
    }
}
