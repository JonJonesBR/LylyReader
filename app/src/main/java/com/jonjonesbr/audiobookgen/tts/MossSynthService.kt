package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File

/** Síntese MOSS isolada para proteger o player e a interface de falhas do ONNX Runtime. */
class MossSynthService : ServicoDeVozIsolada(
    NOTIFICATION_ID,
    descartarEmErroInesperado = true,
    textoPadrao = MENSAGEM_ERRO_GENERICO,
) {
    private var model: MossNative? = null
    private var modelPacoteId: String? = null

    private val binder = object : IMossSynthService.Stub() {
        override fun synthesize(text: String, voiceId: String, outPath: String, paraReproducao: Boolean): String =
            executar(paraReproducao, "síntese MOSS (voz=$voiceId)") {
                gerar(text, voiceId, File(outPath))
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = model != null

    override fun liberarModelo() {
        fecharModelo()
    }

    // Erro sem texto vira a mensagem padrão do MOSS, nunca o nome da exceção.
    override fun textoDoErroInesperado(error: Throwable): String = textoDeErro(error.message, MENSAGEM_ERRO_GENERICO)

    private fun gerar(text: String, voiceId: String, output: File) {
        cancelarAlivio()
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            output.writeBytes(SilentWav.bytes(SILENCE_MS))
            return
        }
        check(MossModelManager.isProntoParaVoz(this, voiceId)) { "Voz MOSS PT-BR indisponível" }
        val pacoteId = MossVozes.pacoteDaVoz(voiceId)
        val atual = model
        val native = if (atual != null && modelPacoteId == pacoteId) {
            atual
        } else {
            fecharModelo()
            MossNative(MossModelManager.prepararPasta(this, pacoteId).absolutePath).also {
                model = it
                modelPacoteId = pacoteId
            }
        }
        val pcm = native.synthesize(text, voiceId)
        require(pcm.isNotEmpty()) { "MOSS não gerou áudio" }
        GravadorWavMono(output, MossVozes.SAMPLE_RATE).use { writer ->
            writer.escrever(pcm)
            writer.finalizar()
        }
    }

    private fun fecharModelo() {
        runCatching { model?.close() }
        model = null
        modelPacoteId = null
    }

    private companion object {
        const val TAG = "MossSynthService"
        const val NOTIFICATION_ID = 2012
        const val SILENCE_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese MOSS"
    }
}
