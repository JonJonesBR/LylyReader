package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.util.MarcaPalavraEdge
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToLong

/** Motor NeuTTS Mini 1 (`libneutts.so` via JNA) hospedado no processo isolado `:neutts`. */
class NeuTtsSynthService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trava = ReentrantLock()
    private val activeCalls = AtomicInteger(0)

    private var modelo: NeuTtsNative? = null
    private var idleRelease: Runnable? = null

    private val motor = PrimeiroPlanoDoMotor(this, NOTIFICATION_ID)

    private data class VozResolvida(val caminhoMtv: String, val transcricao: String, val idioma: String)

    private val binder = object : INeuTtsSynthService.Stub() {
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            paraReproducao: Boolean,
        ): String = executarNoServico(paraReproducao, "síntese (voz=$voiceId)") {
            sintetizarNoMotor(text, voiceId, outPath)
            ""
        }

        override fun createVoice(
            wav24kPath: String,
            transcript: String,
            language: String,
            outMtvPath: String,
            paraReproducao: Boolean,
        ): String = executarNoServico(paraReproducao, "clonagem (idioma=$language)") {
            val avisos = criarVozNoMotor(wav24kPath, transcript, language, outMtvPath)
            if (avisos == 0) "" else "$PREFIXO_AVISO$avisos"
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onTimeout(startId: Int, fgsType: Int) {
        motor.aoTimeout()
    }

    override fun onDestroy() {
        motor.encerrar()
        idleRelease?.let(mainHandler::removeCallbacks)
        trava.withLock {
            descartarModelo()
            idleRelease = null
        }
        super.onDestroy()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun executarNoServico(paraReproducao: Boolean, rotulo: String, bloco: () -> String): String {
        activeCalls.incrementAndGet()
        val cancelarVigia = vigiarSintese(this)
        motor.comecar(paraReproducao)
        return try {
            trava.withLock { comPrioridadeDeSintese(bloco) }
        } catch (error: ErroDeSinteseNeuTts) {
            "$PREFIXO_ERRO${error.message ?: MENSAGEM_ERRO_GENERICO}"
        } catch (error: Throwable) {
            Log.e(TAG, "NeuTTS falhou em $rotulo: ${error.message}", error)
            trava.withLock { descartarModelo() }
            "$PREFIXO_ERRO${error.message ?: error.javaClass.simpleName}"
        } finally {
            cancelarVigia()
            motor.terminar()
            if (activeCalls.decrementAndGet() == 0) {
                trava.withLock { if (modelo != null) scheduleIdleRelease() }
            }
        }
    }

    @Suppress("ThrowsCount")
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String) {
        cancelarIdleRelease()
        val voz = resolverVoz(voiceId)
        if (modelo == null && !NeuTtsModelManager.isModeloBasePronto(this)) {
            throw ErroDeSinteseNeuTts("o pacote NeuTTS Mini 1 não está instalado")
        }
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
            NeuTtsWordMarks.sidecarDe(output).delete()
            return
        }
        val motorAtivo = garantirModelo()
        motorAtivo.openVoice(voz.caminhoMtv, voz.transcricao, voz.idioma)
        val marcas = mutableListOf<MarcaPalavraEdge>()
        val gerouAudio = gravarBlocos(motorAtivo, voz.idioma, text, output, marcas)
        if (!gerouAudio) {
            output.delete()
            NeuTtsWordMarks.sidecarDe(output).delete()
            throw ErroDeSinteseNeuTts("o NeuTTS não gerou áudio válido")
        }
        conferirSaida(output)
        NeuTtsWordMarks.gravarSidecar(output, marcas)
    }

    private fun gravarBlocos(
        motorAtivo: NeuTtsNative,
        idioma: String,
        text: String,
        output: File,
        marcas: MutableList<MarcaPalavraEdge>,
    ): Boolean {
        val blocos = NeuTtsWordMarks.fatiarParaStream(text)
        var totalAmostras = 0L
        return GravadorWavMono(output, NeuTtsVozes.SAMPLE_RATE).use { gravador ->
            for (bloco in blocos) {
                val deslocamentoMs = (totalAmostras * MS_POR_SEGUNDO) / NeuTtsVozes.SAMPLE_RATE
                motorAtivo.synthesizeStream(
                    text = bloco,
                    language = idioma,
                    seed = SEMENTE,
                    onAudio = { pcm, quantidade ->
                        gravador.escrever(pcm, quantidade)
                        totalAmostras += quantidade
                        true
                    },
                    onWord = { _, palavra, inicioS, fimS ->
                        val inicioMs = deslocamentoMs + (inicioS * MS_POR_SEGUNDO).roundToLong()
                        val fimMs = deslocamentoMs + (fimS * MS_POR_SEGUNDO).roundToLong()
                        marcas += MarcaPalavraEdge(inicioMs.coerceAtLeast(0L), fimMs.coerceAtLeast(inicioMs), palavra)
                    },
                )
            }
            if (gravador.temAmostras) {
                gravador.finalizar()
                true
            } else {
                false
            }
        }
    }

    @Suppress("ThrowsCount")
    private fun criarVozNoMotor(
        wav24kPath: String,
        transcript: String,
        language: String,
        outMtvPath: String,
    ): Int {
        cancelarIdleRelease()
        if (!NeuTtsModelManager.isModeloBasePronto(this)) {
            throw ErroDeSinteseNeuTts("baixe o modelo NeuTTS Mini 1 antes de clonar uma voz")
        }
        if (!NeuTtsModelManager.isEncoderReady(this)) {
            throw ErroDeSinteseNeuTts("baixe o encoder de voz do NeuTTS Mini 1 para clonar vozes")
        }
        val wavFile = File(wav24kPath)
        if (!wavFile.isFile) throw ErroDeSinteseNeuTts("arquivo de referência não encontrado")
        val amostras = runCatching { NeuTtsCustomVoices.wav24kParaFloats(wavFile.readBytes()) }
            .getOrElse { throw ErroDeSinteseNeuTts(it.message ?: "referência WAV inválida") }
        File(outMtvPath).parentFile?.mkdirs()
        val motorAtivo = garantirModelo()
        return motorAtivo.createVoice(
            encoderPath = NeuTtsModelManager.arquivoEncoder(this).absolutePath,
            samples = amostras,
            sampleRate = NeuTtsCustomVoices.SAMPLE_RATE,
            transcript = transcript,
            language = language,
            outPath = outMtvPath,
        )
    }

    @Suppress("ThrowsCount")
    private fun resolverVoz(voiceId: String): VozResolvida {
        val fixa = NeuTtsVozes.spec(voiceId)
        if (fixa != null) {
            val arquivo = NeuTtsModelManager.arquivoVozFixa(this, fixa)
            if (!arquivo.isFile) throw ErroDeSinteseNeuTts("arquivo da voz ${fixa.nome} não encontrado")
            return VozResolvida(arquivo.absolutePath, fixa.transcricao, fixa.idioma)
        }
        val clonada = NeuTtsCustomVoices.find(this, voiceId)
            ?: throw ErroDeSinteseNeuTts("voz NeuTTS não reconhecida: $voiceId")
        val arquivo = NeuTtsCustomVoices.file(this, clonada.id)
            ?: throw ErroDeSinteseNeuTts("perfil clonado não encontrado: ${clonada.name}")
        return VozResolvida(arquivo.absolutePath, clonada.transcript, clonada.codigoIdioma)
    }

    private fun garantirModelo(): NeuTtsNative {
        modelo?.let { return it }
        val dataDir = NeuTtsModelManager.garantirDataDir(this)?.absolutePath
        val novo = NeuTtsNative(
            backbonePath = NeuTtsModelManager.arquivoBackbone(this).absolutePath,
            decoderPath = NeuTtsModelManager.arquivoDecoder(this).absolutePath,
            dataDir = dataDir,
        )
        modelo = novo
        return novo
    }

    private fun conferirSaida(output: File) {
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            NeuTtsWordMarks.sidecarDe(output).delete()
            throw ErroDeSinteseNeuTts("WAV NeuTTS inválido (size=${output.length()})")
        }
    }

    private fun cancelarIdleRelease() {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = null
    }

    private fun descartarModelo() {
        runCatching { modelo?.close() }
        modelo = null
    }

    private fun scheduleIdleRelease() {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = Runnable {
            trava.liberarSeLivre(activeCalls) {
                descartarModelo()
                idleRelease = null
                Log.i(TAG, "Modelo NeuTTS ocioso liberado para devolver memória")
            }
        }.also { mainHandler.postDelayed(it, IDLE_RELEASE_DELAY_MS) }
    }

    companion object {
        const val NOTIFICATION_ID = 2013
        const val PREFIXO_AVISO = "WARN:"
        const val PREFIXO_ERRO = "ERR:"
        private const val TAG = "NeuTtsSynthService"
        private const val MIN_AUDIO_BYTES = 500L
        private const val SEMENTE = 42L
        private const val SILENCIO_MS = 400
        private const val MS_POR_SEGUNDO = 1_000L
        private const val MENSAGEM_ERRO_GENERICO = "erro na síntese NeuTTS"
        private const val IDLE_RELEASE_DELAY_MS = 5 * 60_000L
    }
}

/** Erro esperado da síntese/clonagem: a mensagem vai ao cliente como texto de erro. */
private class ErroDeSinteseNeuTts(mensagem: String) : Exception(mensagem)
