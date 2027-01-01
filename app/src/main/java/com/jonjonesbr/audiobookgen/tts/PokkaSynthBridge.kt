package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import java.io.File

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :pokka via [PokkaTtsEngine]. */
object PokkaSynthBridge {
    private const val TAG = "PokkaSynthBridge"
    @Volatile private var appContext: Context? = null

    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @JvmStatic
    @Suppress("ReturnCount")
    fun synthesize(text: String, voiceId: String, outPath: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // A síntese usa runBlocking: chamar na main thread trava o app.
            CrashLogWriter.log(
                IllegalStateException("PokkaSynthBridge.synthesize chamado na main thread"),
                TAG,
                "Síntese bloqueada na main thread (voz=$voiceId)"
            )
            return false
        }
        val context = appContext ?: return false
        if (PokkaVozes.spec(voiceId) == null) return false
        return try {
            val ritmo = AppPrefs(context).ritmo
            TtsChunkCache.synthesizeSync(context, voiceId, ritmo, text, File(outPath)) { temporary ->
                kotlinx.coroutines.runBlocking {
                    PokkaTtsEngine(context).synthesize(text, voiceId, temporary).isSuccess
                }
            }.also { if (!it) Log.w(TAG, "Pokka synthesis failed for voice=$voiceId") }
        } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
            Log.e(TAG, "Pokka synthesis error ($voiceId): ${error.message}", error)
            false
        }
    }
}
