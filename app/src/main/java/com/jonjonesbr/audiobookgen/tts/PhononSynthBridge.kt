package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import java.io.File

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :phonon via [PhononTtsEngine]. */
object PhononSynthBridge {
    private const val TAG = "PhononSynthBridge"
    @Volatile private var appContext: Context? = null

    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @JvmStatic
    fun synthesize(text: String, voiceId: String, outPath: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // A síntese usa runBlocking: chamar na main thread trava o app.
            CrashLogWriter.log(
                IllegalStateException("PhononSynthBridge.synthesize chamado na main thread"),
                TAG,
                "Síntese bloqueada na main thread (voz=$voiceId)"
            )
            return false
        }
        val context = appContext ?: return false
        if (PhononVozes.spec(voiceId) == null) return false
        return try {
            kotlinx.coroutines.runBlocking {
                PhononTtsEngine(context).synthesize(text, voiceId, File(outPath)).isSuccess
            }.also { if (!it) Log.w(TAG, "Phonon synthesis failed for voice=$voiceId") }
        } catch (error: Throwable) {
            Log.e(TAG, "Phonon synthesis error ($voiceId): ${error.message}", error)
            false
        }
    }
}
