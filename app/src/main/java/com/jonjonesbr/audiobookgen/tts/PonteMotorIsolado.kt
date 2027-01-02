package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Fluxo síncrono compartilhado pelas pontes `*SynthBridge` chamadas pelo Python (Chaquopy):
 * bloqueia chamadas na main thread, consulta o [TtsChunkCache] e delega a síntese ao motor isolado.
 */
internal class PonteMotorIsolado(
    private val tag: String,
    private val nomeLog: String,
    private val aceitaVoz: (String) -> Boolean,
    private val sintetizar: suspend (Context, String, String, File) -> Boolean,
) {
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @Suppress("ReturnCount")
    fun synthesize(text: String, voiceId: String, outPath: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // A síntese usa runBlocking: chamar na main thread trava o app.
            CrashLogWriter.log(
                IllegalStateException("$tag.synthesize chamado na main thread"),
                tag,
                "Síntese bloqueada na main thread (voz=$voiceId)",
            )
            return false
        }
        val context = appContext ?: return false
        if (!aceitaVoz(voiceId)) return false
        return try {
            val ritmo = AppPrefs(context).ritmo
            TtsChunkCache.synthesizeSync(context, voiceId, ritmo, text, File(outPath)) { temporary ->
                runBlocking { sintetizar(context, text, voiceId, temporary) }
            }.also { if (!it) Log.w(tag, "$nomeLog synthesis failed for voice=$voiceId") }
        } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
            Log.e(tag, "$nomeLog synthesis error ($voiceId): ${error.message}", error)
            false
        }
    }
}
