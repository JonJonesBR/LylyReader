package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.data.UsoAzureStore
import com.jonjonesbr.audiobookgen.util.ocultarSegredos
import java.io.File

/**
 * Ponte chamada pelo Python (Chaquopy) para sintetizar blocos com o Azure Speech (BYOK)
 * na conversão de audiobook, compartilhando o cache de trechos com a leitura guiada.
 */
object AzureSpeechSynthBridge {
    private const val TAG = "AzureSpeechSynthBridge"

    @Volatile private var appContext: Context? = null
    @Volatile private var ultimoMotivoFalha: String? = null
    private val engine = AzureSpeechTtsEngine()

    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @JvmStatic
    fun ultimoMotivo(): String? = ultimoMotivoFalha

    @JvmStatic
    fun synthesize(texto: String, voiceId: String, outPath: String): Boolean =
        synthesizeComMotivo(texto, voiceId, outPath) == null

    /**
     * Sintetiza e devolve `null` em sucesso ou o motivo sanitizado desta chamada específica em falha,
     * evitando corrida entre workers concorrentes no campo compartilhado [ultimoMotivoFalha].
     */
    @JvmStatic
    @Suppress("TooGenericExceptionCaught")
    fun synthesizeComMotivo(texto: String, voiceId: String, outPath: String): String? {
        val ctx = appContext
        if (ctx == null) {
            val motivo = "ponte Azure Speech nao inicializada"
            ultimoMotivoFalha = motivo
            return motivo
        }
        var motivoChamada: String? = null
        return try {
            val prefs = AppPrefs(ctx)
            val config = AzureSpeechConfig(
                apiKey = SecurePreferences.getAzureSpeechKey(ctx),
                region = prefs.azureSpeechRegion
            )
            val ritmo = prefs.ritmo
            val outFile = File(outPath)
            val ok = TtsChunkCache.synthesizeSync(ctx, voiceId, ritmo, texto, outFile) { destino ->
                engine.synthesizeSync(texto, voiceId, config, ritmo, destino).fold(
                    onSuccess = {
                        UsoAzureStore.registrar(ctx, texto.length)
                        true
                    },
                    onFailure = { erro ->
                        val motivo = ocultarSegredos(erro.message ?: erro.javaClass.simpleName)
                        motivoChamada = motivo
                        Log.w(TAG, "Falha na sintese Azure Speech ($voiceId): $motivo")
                        false
                    }
                )
            }
            if (ok) {
                ultimoMotivoFalha = null
                null
            } else {
                val motivo = motivoChamada ?: "falha ao sintetizar áudio válido"
                ultimoMotivoFalha = motivo
                motivo
            }
        } catch (t: Throwable) {
            val motivo = ocultarSegredos(t.message ?: t.javaClass.simpleName)
            ultimoMotivoFalha = motivo
            Log.e(TAG, "Erro na sintese Azure Speech ($voiceId): $motivo")
            motivo
        }
    }
}
