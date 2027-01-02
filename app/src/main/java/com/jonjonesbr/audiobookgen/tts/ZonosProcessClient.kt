package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor ZONOS3-Mini, que roda no processo :zonos. */
internal object ZonosProcessClient : ClienteDeVozIsolada<IZonosSynthService>(
    nome = "Zonos",
    vinculo = VinculoDeProcesso<IZonosSynthService>(
        ":zonos",
        ZonosSynthService::class.java,
        { IZonosSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "zonos_lento",
) {
    /** Mensagem devolvida quando o processo :zonos morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do ZONOS3-Mini foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, paraReproducao).ifBlank { null }
        }

    /** Pré-carrega o modelo e a voz no processo `:zonos`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }

    /** Converte um arquivo de pesos no processo isolado `:zonos`, evitando JNI nativo na UI. */
    suspend fun converter(context: Context, origem: File, destino: File): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.converter(origem.absolutePath, destino.absolutePath).ifBlank { null }
        }
}
