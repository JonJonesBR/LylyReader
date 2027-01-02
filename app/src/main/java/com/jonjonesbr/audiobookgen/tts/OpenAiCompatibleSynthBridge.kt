package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.util.ocultarSegredos
import java.io.File

/** Ponte Python para síntese compatível com OpenAI na conversão, com cache compartilhado com a guiada. */
object OpenAiCompatibleSynthBridge {
    private const val TAG = "OpenAiSynthBridge"

    @Volatile private var appContext: Context? = null
    @Volatile private var ultimoMotivo: String? = null
    private val engine = OpenAiCompatibleTtsEngine()

    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @JvmStatic
    fun ultimoMotivo(): String? = ultimoMotivo

    @JvmStatic
    fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        synthesizeComMotivo(text, voiceId, outPath) == null

    /**
     * Sintetiza e devolve `null` em sucesso ou o motivo sanitizado desta chamada específica em falha,
     * evitando corrida entre workers concorrentes no campo compartilhado [ultimoMotivo].
     */
    @JvmStatic
    @Suppress("TooGenericExceptionCaught")
    fun synthesizeComMotivo(text: String, voiceId: String, outPath: String): String? {
        val ctx = appContext ?: return "ponte OpenAI nao inicializada"
        var motivoChamada: String? = null
        return try {
            val prefs = AppPrefs(ctx)
            val ritmo = prefs.ritmo
            val config = OpenAiTtsConfig(
                baseUrl = prefs.openAiTtsUrl,
                apiKey = SecurePreferences.getOpenAiTtsKey(ctx),
                model = prefs.openAiTtsModel,
                instructions = prefs.openAiTtsInstructions
            )
            val ok = TtsChunkCache.synthesizeSync(ctx, voiceId, ritmo, text, File(outPath)) { temporary ->
                val result = engine.synthesizeSync(text, voiceId, config, ritmo, temporary)
                if (result.isFailure) {
                    motivoChamada = ocultarSegredos(result.exceptionOrNull()?.message ?: "motivo desconhecido")
                }
                result.isSuccess
            }
            if (ok) {
                ultimoMotivo = null
                null
            } else {
                val motivo = motivoChamada ?: "falha ao sintetizar áudio válido"
                ultimoMotivo = motivo
                motivo
            }
        } catch (t: Throwable) {
            // Sem o Throwable no log: a mensagem dele pode trazer a chave da API, então passa por ocultarSegredos.
            val motivo = ocultarSegredos(t.message ?: t.javaClass.simpleName)
            ultimoMotivo = motivo
            Log.e(TAG, "Erro na síntese ($voiceId): $motivo")
            motivo
        }
    }
}
