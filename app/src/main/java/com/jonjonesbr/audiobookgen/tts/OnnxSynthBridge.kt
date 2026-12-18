package com.jonjonesbr.audiobookgen.tts
import android.content.Context
import android.util.Log
import java.io.File
/** Ponte Python para síntese Kotlin Supertonic na conversão de audiobook. */
object OnnxSynthBridge {
    private const val TAG = "OnnxSynthBridge"
    @Volatile private var appContext: Context? = null
    @Volatile private var engine: OnnxTtsEngine? = null

    /** Costura usada pelos testes instrumentados para simular síntese Supertonic sem baixar modelos. */
    @Volatile internal var sinteseParaTestes: ((texto: String, voz: String, destino: File) -> Boolean)? = null

    @JvmStatic fun init(context: Context) { appContext = context.applicationContext }

    /** Ajustes que mudam o áudio Supertonic sem entrar no hash do job: gravados no progress.json para a retomada. */
    @JvmStatic fun assinaturaAjustes(): String {
        val ctx = appContext ?: return ""
        val prefs = com.jonjonesbr.audiobookgen.data.AppPrefs(ctx)
        // Formato fixo por compatibilidade com `_retomada_compativel` do Python: a folga de frases curtas saiu,
        // então a parte "folga" fica sempre em 0.
        return "st=${prefs.supertonicSteps};folga=0"
    }
    @JvmStatic fun assinaturaV3(): String {
        val ctx = appContext ?: return ""
        return com.jonjonesbr.audiobookgen.data.AppPrefs(ctx).narracaoV3.assinatura
    }
    @Synchronized private fun engine(): OnnxTtsEngine? {
        val ctx = appContext ?: return null
        return engine ?: OnnxTtsEngine(ctx).also { engine = it }
    }
    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean {
        sinteseParaTestes?.let { hook ->
            return try {
                val destino = File(outPath)
                destino.parentFile?.mkdirs()
                hook(text, voiceId, destino)
            } catch (t: Throwable) {
                Log.e(TAG, "Erro na síntese de teste ($voiceId): " + t.message, t)
                false
            }
        }
        val ctx = appContext ?: return false
        val eng = engine() ?: return false
        return try {
            val prefs = com.jonjonesbr.audiobookgen.data.AppPrefs(ctx)
            val plano = PlanoSupertonic(text, voiceId, prefs.narracaoV3)
            TtsChunkCache.synthesizeSync(ctx, voiceId, prefs.ritmo, plano.chave, File(outPath)) { temporary ->
                kotlinx.coroutines.runBlocking { plano.sintetizar(eng, temporary).isSuccess }
            }.also { if (!it) Log.w(TAG, "Síntese ONNX falhou para voz=$voiceId") }
        } catch (t: Throwable) {
            Log.e(TAG, "Erro na síntese ($voiceId): " + t.message, t)
            false
        }
    }
}