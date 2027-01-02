package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Síntese ZONOS3-Mini isolada para proteger o player e a interface de falhas do motor nativo. */
class ZonosSynthService : ServicoDeVozIsolada(
    NOTIFICATION_ID,
    descartarEmErroInesperado = true,
    textoPadrao = MENSAGEM_ERRO_GENERICO,
) {
    private var model: ZonosNative? = null
    private var vozLida: Pair<String, FloatArray>? = null

    private val binder = object : IZonosSynthService.Stub() {
        override fun synthesize(text: String, voiceId: String, outPath: String, paraReproducao: Boolean): String =
            executar(paraReproducao, "síntese ZONOS3-Mini (voz=$voiceId)") {
                gerar(text, voiceId, File(outPath))
                ""
            }

        override fun preAquecer(voiceId: String): String =
            executar(
                paraReproducao = false,
                descricao = "pré-aquecimento ZONOS3-Mini (voz=$voiceId)",
                entrarEmPrimeiroPlano = false,
                atrasoOciosoAposMs = OCIOSIDADE_PRE_AQUECIMENTO_MS,
            ) {
                garantirModelo(voiceId)
                ""
            }

        override fun converter(origem: String, destino: String): String =
            executar(false, "conversão ZONOS3-Mini") {
                ZonosJni.convert(origem.toByteArray(), destino.toByteArray())
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = model != null

    override fun liberarModelo() {
        fecharModelo()
    }

    // Erro sem texto vira a mensagem padrão do ZONOS3-Mini, nunca o nome da exceção.
    override fun textoDoErroInesperado(error: Throwable): String = textoDeErro(error.message, MENSAGEM_ERRO_GENERICO)

    private fun garantirModelo(voiceId: String): Triple<ZonosVozes.Spec, ZonosNative, FloatArray> {
        cancelarAlivio()
        val spec = ZonosVozes.spec(voiceId) ?: throw ErroDeSintese("Voz ZONOS3-Mini desconhecida: $voiceId")
        if (!ZonosModelManager.isReady(this)) throw ErroDeSintese("Voz ZONOS3-Mini indisponível")
        val native = model ?: ZonosNative(ZonosModelManager.pastaDoModelo(this)).also { model = it }
        return Triple(spec, native, lerVoz(spec))
    }

    private fun gerar(text: String, voiceId: String, output: File) {
        cancelarAlivio()
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            output.writeBytes(SilentWav.bytes(SILENCE_MS))
            return
        }
        val (spec, native, vetorVoz) = garantirModelo(voiceId)
        val gerou = native.sintetizarParaWav(text, spec.idioma, vetorVoz, output)
        if (!gerou) throw ErroDeSintese("ZONOS3-Mini não gerou áudio")
    }

    // Guarda só a última voz lida: a leitura usa uma voz por vez.
    private fun lerVoz(spec: ZonosVozes.Spec): FloatArray {
        vozLida?.takeIf { it.first == spec.voiceId }?.let { return it.second }
        val bytes = assets.open(spec.asset).use { it.readBytes() }
        if (bytes.size != TAMANHO_VOZ_BYTES) throw ErroDeSintese("Voz ZONOS3-Mini inválida: ${spec.asset}")
        val floats = FloatArray(TAMANHO_VOZ_BYTES / BYTES_POR_FLOAT)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        vozLida = spec.voiceId to floats
        return floats
    }

    private fun fecharModelo() {
        runCatching { model?.close() }
        model = null
    }

    private companion object {
        const val TAG = "ZonosSynthService"
        const val NOTIFICATION_ID = 2014
        const val SILENCE_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese ZONOS3-Mini"
        const val TAMANHO_VOZ_BYTES = 768
        const val BYTES_POR_FLOAT = 4
    }
}
