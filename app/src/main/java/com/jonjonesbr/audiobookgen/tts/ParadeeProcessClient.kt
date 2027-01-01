package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor nativo Paradee, que roda no processo :paradee. */
internal object ParadeeProcessClient : ClienteDeVozIsolada<IParadeeSynthService>(
    nome = "Paradee",
    vinculo = VinculoDeProcesso<IParadeeSynthService>(
        ":paradee",
        ParadeeSynthService::class.java,
        { IParadeeSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "paradee_lento",
) {
    /** Mensagem devolvida quando o processo :paradee morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do Paradee foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File, speed: Float): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, speed, paraReproducao).ifBlank { null }
        }

    /** Pré-carrega o modelo e a voz no processo `:paradee`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }
}
