package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Síntese Pokka isolada para proteger o player e a interface de falhas do motor nativo. */
class PokkaSynthService : ServicoDeVozIsolada(
    NOTIFICATION_ID,
    descartarEmErroInesperado = true,
    textoPadrao = MENSAGEM_ERRO_GENERICO,
) {
    private var model: PokkaNative? = null
    private var modelPacoteId: String? = null
    private var vozLida: Pair<String, FloatArray>? = null

    private val binder = object : IPokkaSynthService.Stub() {
        override fun synthesize(text: String, voiceId: String, outPath: String, paraReproducao: Boolean): String =
            executar(paraReproducao, "síntese Pokka (voz=$voiceId)") {
                gerar(text, voiceId, File(outPath))
                ""
            }

        override fun preAquecer(voiceId: String): String =
            executar(
                paraReproducao = false,
                descricao = "pré-aquecimento Pokka (voz=$voiceId)",
                entrarEmPrimeiroPlano = false,
                atrasoOciosoAposMs = if (PokkaVozes.eh421M(voiceId)) OCIOSIDADE_PRE_AQUECIMENTO_MS else null,
            ) {
                garantirModelo(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = model != null

    override fun liberarModelo() {
        fecharModelo()
    }

    // Erro sem texto vira a mensagem padrão do Pokka, nunca o nome da exceção.
    override fun textoDoErroInesperado(error: Throwable): String = textoDeErro(error.message, MENSAGEM_ERRO_GENERICO)

    private fun garantirModelo(voiceId: String): Triple<PokkaVozes.Spec, PokkaNative, FloatArray> {
        cancelarAlivio()
        val spec = PokkaVozes.spec(voiceId) ?: throw ErroDeSintese("Voz Pokka desconhecida: $voiceId")
        if (!PokkaModelManager.isProntoParaVoz(this, voiceId)) throw ErroDeSintese("Voz Pokka indisponível")
        val atual = model
        // Um modelo na memória por vez: trocar de pacote fecha o anterior antes de abrir o outro.
        val native = if (atual != null && modelPacoteId == spec.pacoteId) {
            atual
        } else {
            fecharModelo()
            PokkaNative(PokkaModelManager.pastaDoPacote(this, spec.pacoteId).absolutePath).also {
                model = it
                modelPacoteId = spec.pacoteId
            }
        }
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
        val gerou = native.sintetizarParaWav(text, spec.idioma, spec.variedade, vetorVoz, output)
        if (!gerou) throw ErroDeSintese("Pokka não gerou áudio")
    }

    // Guarda só a última voz lida: a leitura usa uma voz por vez.
    private fun lerVoz(spec: PokkaVozes.Spec): FloatArray {
        vozLida?.takeIf { it.first == spec.voiceId }?.let { return it.second }
        val bytes = assets.open(spec.asset).use { it.readBytes() }
        if (bytes.isEmpty() || bytes.size % BYTES_POR_QUADRO != 0) {
            throw ErroDeSintese("Voz Pokka inválida: ${spec.asset}")
        }
        val floats = FloatArray(bytes.size / BYTES_POR_FLOAT)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        vozLida = spec.voiceId to floats
        return floats
    }

    private fun fecharModelo() {
        runCatching { model?.close() }
        model = null
        modelPacoteId = null
    }

    private companion object {
        const val TAG = "PokkaSynthService"
        const val NOTIFICATION_ID = 2015
        const val SILENCE_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese Pokka"

        // 32 valores de 4 bytes por quadro: o vetor de voz tem de ser um número inteiro de quadros.
        const val BYTES_POR_FLOAT = 4
        const val BYTES_POR_QUADRO = 128
    }
}
