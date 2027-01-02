package com.jonjonesbr.audiobookgen.tts

import android.content.Context

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :zonos via [ZonosTtsEngine]. */
object ZonosSynthBridge {
    private val ponte = PonteMotorIsolado(
        tag = "ZonosSynthBridge",
        nomeLog = "ZONOS3-Mini",
        aceitaVoz = { voiceId -> ZonosVozes.spec(voiceId) != null },
        sintetizar = { context, text, voiceId, out ->
            ZonosTtsEngine(context).synthesize(text, voiceId, out).isSuccess
        },
    )

    @JvmStatic fun init(context: Context) = ponte.init(context)

    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        ponte.synthesize(text, voiceId, outPath)
}
