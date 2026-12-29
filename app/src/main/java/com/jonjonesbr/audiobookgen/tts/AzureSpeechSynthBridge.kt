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
    @Suppress("TooGenericExceptionCaught")
    fun synthesize(texto: String, voiceId: String, outPath: String): Boolean {
        val ctx = appContext
        if (ctx == null) {
            ultimoMotivoFalha = "ponte Azure Speech nao inicializada"
            return false
        }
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
                    ultimoMotivoFalha = null
                    true
                },
                onFailure = { erro ->
                    val motivo = ocultarSegredos(erro.message ?: erro.javaClass.simpleName)
                    ultimoMotivoFalha = motivo
                    Log.w(TAG, "Falha na sintese Azure Speech ($voiceId): $motivo")
                    false
                }
            )
        }
        if (ok) ultimoMotivoFalha = null
        return ok
    }
}
