package com.jonjonesbr.audiobookgen.tts

import android.content.Context

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo `:neutts` via [NeuTtsTtsEngine]. */
object NeuTtsSynthBridge {
    private val ponte = PonteMotorIsolado(
        tag = "NeuTtsSynthBridge",
        nomeLog = "NeuTTS",
        aceitaVoz = { voiceId -> NeuTtsVozes.spec(voiceId) != null || NeuTtsCustomVoices.isCustom(voiceId) },
        sintetizar = { context, text, voiceId, out ->
            NeuTtsTtsEngine(context).synthesize(text, voiceId, out).isSuccess
        },
    )

    @JvmStatic fun init(context: Context) = ponte.init(context)

    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        ponte.synthesize(text, voiceId, outPath)
}
