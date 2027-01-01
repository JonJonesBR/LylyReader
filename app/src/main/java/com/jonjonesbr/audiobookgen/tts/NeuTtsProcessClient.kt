package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import java.io.File

/** Cliente IPC serial do motor nativo NeuTTS Mini 1, que roda no processo `:neutts`. */
internal object NeuTtsProcessClient : ClienteDeVozIsolada<INeuTtsSynthService>(
    nome = "NeuTTS",
    vinculo = VinculoDeProcesso<INeuTtsSynthService>(
        ":neutts",
        NeuTtsSynthService::class.java,
        { INeuTtsSynthService.Stub.asInterface(it) },
    ),
    chaveLento = "neutts_lento",
) {
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do NeuTTS foi encerrado durante a síntese"

    override val mensagemProcessoEncerrado: String
        get() = MENSAGEM_PROCESSO_ENCERRADO

    data class ResultadoClonagemIpc(val erro: String? = null, val avisosBitmask: Int = 0)

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? =
        chamar(context, PedidoDeVoz(text, voiceId), desfechoPadrao()) { svc, paraReproducao ->
            svc.synthesize(text, voiceId, output.absolutePath, paraReproducao)
                .removePrefix(NeuTtsSynthService.PREFIXO_ERRO)
                .ifBlank { null }
        }

    /** Pré-carrega o modelo e o perfil da voz no processo `:neutts`, sem sintetizar áudio. */
    suspend fun preAquecer(context: Context, voiceId: String): String? =
        chamar(context, null, desfechoPadrao()) { svc, _ ->
            svc.preAquecer(voiceId)
                .removePrefix(NeuTtsSynthService.PREFIXO_ERRO)
                .ifBlank { null }
        }

    /** Cria um perfil `.mtv` no processo `:neutts` usando o encoder de voz GGUF. */
    suspend fun createVoice(
        context: Context,
        wav24k: File,
        transcript: String,
        language: String,
        outputMtv: File,
    ): ResultadoClonagemIpc = chamar(context, null, desfechoClonagem()) { svc, _ ->
        val resposta = svc.createVoice(wav24k.absolutePath, transcript, language, outputMtv.absolutePath, false)
        when {
            resposta.isBlank() -> ResultadoClonagemIpc()
            resposta.startsWith(NeuTtsSynthService.PREFIXO_AVISO) -> {
                val mascara = resposta.removePrefix(NeuTtsSynthService.PREFIXO_AVISO).toIntOrNull() ?: 0
                ResultadoClonagemIpc(avisosBitmask = mascara)
            }
            else -> ResultadoClonagemIpc(erro = resposta.removePrefix(NeuTtsSynthService.PREFIXO_ERRO))
        }
    }

    private fun desfechoClonagem() = Desfecho<ResultadoClonagemIpc>(
        semConexao = { ResultadoClonagemIpc(erro = "não foi possível conectar ao processo NeuTTS") },
        processoEncerrado = { ResultadoClonagemIpc(erro = MENSAGEM_PROCESSO_ENCERRADO) },
        erroIpc = { ResultadoClonagemIpc(erro = "erro de IPC com o serviço NeuTTS: ${it.message}") },
    )
}
