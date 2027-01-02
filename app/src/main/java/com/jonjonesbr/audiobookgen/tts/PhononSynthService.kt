package com.jonjonesbr.audiobookgen.tts

import android.content.Intent
import android.os.IBinder
import java.io.File

/** Motor Phonon (libptts_ffi.so via JNA) hospedado no processo `:phonon`, fora da UI e do player. */
class PhononSynthService : ServicoDeVozIsolada(
    NOTIFICATION_ID,
    descartarEmErroInesperado = true,
    textoPadrao = MENSAGEM_ERRO_GENERICO,
) {
    private val gerenciador = GerenciadorModeloPhonon(::PhononNative)

    private val binder = object : IPhononSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            paraReproducao: Boolean
        ): String = executar(paraReproducao, "síntese Phonon (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath)
            ""
        }

        override fun preAquecer(voiceId: String): String =
            executar(false, "pré-aquecimento Phonon (voz=$voiceId)", entrarEmPrimeiroPlano = false) {
                prepararVoz(voiceId)
                ""
            }
    }

    override val nomeParaLog = TAG

    override fun onBind(intent: Intent?): IBinder = binder

    override fun temModeloCarregado(): Boolean = gerenciador.temModeloCarregado

    override fun liberarModelo() {
        gerenciador.liberar()
    }

    /** Valida voz/pacote, abre o modelo nativo e aplica idioma e timbre (chamar com a trava). */
    private fun prepararVoz(voiceId: String): PhononModelo {
        cancelarAlivio()
        val spec = PhononVozes.spec(voiceId) ?: throw ErroDeSintese("voz Phonon não reconhecida: $voiceId")
        if (!PhononModelManager.isProntoParaVoz(this, voiceId)) {
            throw ErroDeSintese("pacote Phonon não está instalado")
        }
        return gerenciador.preparar(spec) { pacoteId ->
            PhononModelManager.pastaDoModelo(this, pacoteId).absolutePath
        }
    }

    /** Sintetiza no motor (chamar com a trava). Erros esperados saem como [ErroDeSintese]. */
    @Suppress("ThrowsCount")
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String) {
        cancelarAlivio()
        val spec = PhononVozes.spec(voiceId) ?: throw ErroDeSintese("voz Phonon não reconhecida: $voiceId")
        if (!PhononModelManager.isProntoParaVoz(this, voiceId)) {
            throw ErroDeSintese("pacote Phonon não está instalado")
        }
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            // Nada falável no trecho (ex.: "***"): um silêncio curto no lugar do áudio, sem carregar o modelo.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
            return
        }
        val motorAtivo = gerenciador.preparar(spec) { pacoteId ->
            PhononModelManager.pastaDoModelo(this, pacoteId).absolutePath
        }
        val gerouAudio = GravadorWavMono(output, PhononVozes.SAMPLE_RATE).use { gravador ->
            motorAtivo.sintetizar(text) { pcm, quantidade ->
                gravador.escrever(pcm, quantidade)
                true
            }
            if (gravador.temAmostras) {
                gravador.finalizar()
                true
            } else {
                false
            }
        }
        if (!gerouAudio) {
            output.delete()
            throw ErroDeSintese("o Phonon não gerou áudio válido")
        }
        conferirSaida(output)
    }

    private fun conferirSaida(output: File) {
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            throw ErroDeSintese("WAV Phonon inválido (size=${output.length()})")
        }
    }

    private companion object {
        const val TAG = "PhononSynthService"
        const val NOTIFICATION_ID = 2005
        const val MIN_AUDIO_BYTES = 500L
        const val SILENCIO_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese Phonon"
    }
}
