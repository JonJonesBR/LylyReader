package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Configuração fixa de um adaptador de motor isolado na leitura guiada. */
internal class ConfigMotorIsolado(
    val tag: String,
    val nomeLog: String,
    val eventoDiagnostico: String,
    val mensagemProcessoEncerrado: String,
    val esperaRetentativaMs: Long = MotorIsoladoTtsEngine.ESPERA_RETENTATIVA_PADRAO_MS,
    val aoSilencio: (File) -> Unit = {},
)

/**
 * Fluxo comum dos motores locais que rodam em processo isolado: entrega silêncio curto para
 * trechos sem fala, valida voz/pacote, registra diagnóstico e tenta mais uma vez quando o processo
 * morre no meio da síntese.
 */
internal class MotorIsoladoTtsEngine(
    private val context: Context,
    private val config: ConfigMotorIsolado,
) {
    @Volatile private var lastError: String? = null

    fun ultimoErro(): String? = lastError

    suspend fun synthesize(
        texto: String,
        voiceId: String,
        outputFile: File,
        validar: () -> String?,
        chamarProcesso: suspend () -> String?,
    ): Result<File> = withContext(Dispatchers.IO) {
        if (textoSemFala(texto)) {
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(SilentWav.bytes(SILENCE_MS))
            config.aoSilencio(outputFile)
            lastError = null
            Result.success(outputFile)
        } else {
            val erroValidacao = validar()
            if (erroValidacao != null) {
                failure(erroValidacao)
            } else {
                executarComRetentativa(texto, voiceId, outputFile, chamarProcesso)
            }
        }
    }

    private suspend fun executarComRetentativa(
        texto: String,
        voiceId: String,
        outputFile: File,
        chamarProcesso: suspend () -> String?,
    ): Result<File> {
        var error: String? = null
        for (tentativa in 1..MAX_TENTATIVAS) {
            val inicioNs = System.nanoTime()
            error = chamarProcesso()
            DiagnosticoSintese.registrar(
                context, config.eventoDiagnostico,
                "voz" to voiceId, "chars" to texto.length,
                "ms" to (System.nanoTime() - inicioNs) / NS_POR_MS,
                "bytes" to outputFile.length(), "erro" to error,
                "tentativa" to tentativa, "texto" to texto,
            )
            if (error != config.mensagemProcessoEncerrado) break
            if (tentativa < MAX_TENTATIVAS && config.esperaRetentativaMs > 0L) {
                delay(config.esperaRetentativaMs)
            }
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
        Log.e(config.tag, "${config.nomeLog} synthesis failed: $message")
        return Result.failure(IllegalStateException(message))
    }

    companion object {
        const val SILENCE_MS = 400
        const val NS_POR_MS = 1_000_000L
        const val MAX_TENTATIVAS = 2
        const val ESPERA_RETENTATIVA_PADRAO_MS = 1_000L
        const val RITMO_PORCENTO_BASE = 100f
    }
}

/** Verdadeiro quando o texto não tem nenhuma letra nem dígito: nada a falar, só símbolos. */
internal fun textoSemFala(texto: String): Boolean = texto.none { it.isLetterOrDigit() }
