package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC do processo `:kitten`. */
internal object KittenProcessClient : ClienteDeVozIsolada<IKittenSynthService>(
    nome = "KittenTTS 2",
    vinculo = VinculoDeProcesso<IKittenSynthService>(
        ":kitten",
        KittenSynthService::class.java,
        { IKittenSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "kitten_lento",
) {
    const val MENSAGEM_PROCESSO_ENCERRADO = "processo :kitten encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        speed: Float,
    ): String? = chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
        svc.synthesize(text, voiceId, outputFile.absolutePath, speed, paraReproducao).takeIf { it.isNotEmpty() }
    }

    /** Pré-carrega o modelo e a voz no processo `:kitten`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }
}
