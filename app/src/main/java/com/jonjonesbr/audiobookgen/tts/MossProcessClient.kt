package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor nativo Moss, que roda no processo :moss. */
internal object MossProcessClient : ClienteDeVozIsolada<IMossSynthService>(
    nome = "Moss",
    vinculo = VinculoDeProcesso<IMossSynthService>(
        ":moss",
        MossSynthService::class.java,
        { IMossSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "moss_lento",
) {
    /** Mensagem devolvida quando o processo :moss morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do Moss foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, paraReproducao).ifBlank { null }
        }

    /** Pré-carrega o modelo no processo `:moss`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }

    /** Converte os pesos no processo isolado `:moss`, evitando JNI nativo na UI. */
    suspend fun converter(context: Context, pasta: File): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.converter(pasta.absolutePath).ifBlank { null }
        }
}
