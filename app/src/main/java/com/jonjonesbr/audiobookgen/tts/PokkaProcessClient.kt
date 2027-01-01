package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor Pokka, que roda no processo :pokka. */
internal object PokkaProcessClient : ClienteDeVozIsolada<IPokkaSynthService>(
    nome = "Pokka",
    vinculo = VinculoDeProcesso<IPokkaSynthService>(
        ":pokka",
        PokkaSynthService::class.java,
        { IPokkaSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "pokka_lento",
) {
    /** Mensagem devolvida quando o processo :pokka morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do Pokka foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, paraReproducao).ifBlank { null }
        }

    /** Pré-carrega o modelo e a voz no processo `:pokka`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }
}
