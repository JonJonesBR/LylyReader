package com.jonjonesbr.audiobookgen.tts

import android.content.Context

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :phonon via [PhononTtsEngine]. */
object PhononSynthBridge {
    private val ponte = PonteMotorIsolado(
        tag = "PhononSynthBridge",
        nomeLog = "Phonon",
        aceitaVoz = { voiceId -> PhononVozes.spec(voiceId) != null },
        sintetizar = { context, text, voiceId, out ->
            PhononTtsEngine(context).synthesize(text, voiceId, out).isSuccess
        },
    )

    @JvmStatic fun init(context: Context) = ponte.init(context)

    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        ponte.synthesize(text, voiceId, outPath)
}
