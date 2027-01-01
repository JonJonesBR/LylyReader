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
    // Um modelo carregado por vez, de um pacote. Voz e idioma atuais evitam reconfigurar a cada síntese.
    private var modelo: PhononNative? = null
    private var pacoteAtual: String? = null
    private var idiomaAtual: String? = null
    private var vozAtual: String? = null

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

    override fun temModeloCarregado(): Boolean = modelo != null

    override fun liberarModelo() {
        runCatching { modelo?.close() }
        modelo = null
        pacoteAtual = null
        idiomaAtual = null
        vozAtual = null
    }

    /** Valida voz/pacote, abre o modelo nativo e aplica idioma e timbre (chamar com a trava). */
    private fun prepararVoz(voiceId: String): PhononNative {
        cancelarAlivio()
        val spec = PhononVozes.spec(voiceId) ?: throw ErroDeSintese("voz Phonon não reconhecida: $voiceId")
        if (pacoteAtual != spec.pacoteId && !PhononModelManager.isReady(this, spec.pacoteId)) {
            throw ErroDeSintese("pacote Phonon não está instalado")
        }
        val motorAtivo = garantirModelo(spec.pacoteId)
        configurar(motorAtivo, spec)
        return motorAtivo
    }

    /** Sintetiza no motor (chamar com a trava). Erros esperados saem como [ErroDeSintese]. */
    @Suppress("ThrowsCount")
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String) {
        cancelarAlivio()
        val spec = PhononVozes.spec(voiceId) ?: throw ErroDeSintese("voz Phonon não reconhecida: $voiceId")
        if (pacoteAtual != spec.pacoteId && !PhononModelManager.isReady(this, spec.pacoteId)) {
            throw ErroDeSintese("pacote Phonon não está instalado")
        }
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            // Nada falável no trecho (ex.: "***"): um silêncio curto no lugar do áudio, sem carregar o modelo.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
            return
        }
        val motorAtivo = garantirModelo(spec.pacoteId)
        configurar(motorAtivo, spec)
        val gerouAudio = GravadorWavMono(output, PhononVozes.SAMPLE_RATE).use { gravador ->
            motorAtivo.speak(text) { pcm, quantidade ->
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

    /** Abre o modelo do pacote pedido; se outro pacote estava aberto, fecha-o antes (um por vez). */
    private fun garantirModelo(pacoteId: String): PhononNative {
        val atual = modelo
        if (atual != null && pacoteAtual == pacoteId) return atual
        liberarModelo()
        val novo = PhononNative(PhononModelManager.pastaDoModelo(this, pacoteId).absolutePath, IDIOMA_INICIAL)
        // Semente fixa: a mesma frase sai igual de uma síntese para outra. Vale até ser trocada.
        novo.setSeed(SEMENTE)
        modelo = novo
        pacoteAtual = pacoteId
        idiomaAtual = IDIOMA_INICIAL
        vozAtual = null
        return novo
    }

    private fun configurar(motorAtivo: PhononNative, spec: PhononVozes.Spec) {
        if (idiomaAtual != spec.idioma) {
            motorAtivo.setLanguage(spec.idioma)
            idiomaAtual = spec.idioma
            // Trocar o idioma pode mexer na voz: ela é reaplicada abaixo.
            vozAtual = null
        }
        if (vozAtual != spec.hashId) {
            motorAtivo.setVoice(spec.hashId)
            vozAtual = spec.hashId
        }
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
        const val IDIOMA_INICIAL = "pt"
        const val SEMENTE = 0L
        const val SILENCIO_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese Phonon"
    }
}
