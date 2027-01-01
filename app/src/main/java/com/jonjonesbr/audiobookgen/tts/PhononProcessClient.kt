package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor nativo Phonon, que roda no processo :phonon. */
internal object PhononProcessClient : ClienteDeVozIsolada<IPhononSynthService>(
    nome = "Phonon",
    vinculo = VinculoDeProcesso<IPhononSynthService>(
        ":phonon",
        PhononSynthService::class.java,
        { IPhononSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "phonon_lento",
) {
    /** Mensagem devolvida quando o processo :phonon morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do Phonon foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, paraReproducao).ifBlank { null }
        }

    /** Pré-carrega o modelo e a voz no processo `:phonon`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId).ifBlank { null }
        }
}
