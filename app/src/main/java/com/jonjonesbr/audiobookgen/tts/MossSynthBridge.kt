package com.jonjonesbr.audiobookgen.tts

import android.content.Context

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :moss via [MossTtsEngine]. */
object MossSynthBridge {
    private val ponte = PonteMotorIsolado(
        tag = "MossSynthBridge",
        nomeLog = "Moss",
        aceitaVoz = MossVozes::aceita,
        sintetizar = { context, text, voiceId, out ->
            MossTtsEngine(context).synthesize(text, voiceId, out).isSuccess
        },
    )

    @JvmStatic fun init(context: Context) = ponte.init(context)

    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        ponte.synthesize(text, voiceId, outPath)
}
