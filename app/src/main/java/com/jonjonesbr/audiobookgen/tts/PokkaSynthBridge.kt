package com.jonjonesbr.audiobookgen.tts

import android.content.Context

/** Ponte síncrona do audiobook (Chaquopy): a síntese roda no processo :pokka via [PokkaTtsEngine]. */
object PokkaSynthBridge {
    private val ponte = PonteMotorIsolado(
        tag = "PokkaSynthBridge",
        nomeLog = "Pokka",
        aceitaVoz = { voiceId -> PokkaVozes.spec(voiceId) != null },
        sintetizar = { context, text, voiceId, out ->
            PokkaTtsEngine(context).synthesize(text, voiceId, out).isSuccess
        },
    )

    @JvmStatic fun init(context: Context) = ponte.init(context)

    @JvmStatic fun synthesize(text: String, voiceId: String, outPath: String): Boolean =
        ponte.synthesize(text, voiceId, outPath)
}
