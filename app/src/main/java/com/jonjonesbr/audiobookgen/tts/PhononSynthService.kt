package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Motor Phonon (libptts_ffi.so via JNA) hospedado no processo `:phonon`, fora da UI e do player. */
class PhononSynthService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trava = ReentrantLock()
    private val activeCalls = AtomicInteger(0)

    // Um modelo carregado por vez. Voz e idioma atuais evitam reconfigurar a cada síntese.
    private var modelo: PhononNative? = null
    private var idiomaAtual: String? = null
    private var vozAtual: String? = null
    private var idleRelease: Runnable? = null

    // Primeiro plano do processo: entra na primeira síntese e sai 60 s depois da última.
    private val motor = PrimeiroPlanoDoMotor(this, NOTIFICATION_ID)

    private val binder = object : IPhononSynthService.Stub() {
        @Suppress("TooGenericExceptionCaught")
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            paraReproducao: Boolean
        ): String {
            activeCalls.incrementAndGet()
            val cancelarVigia = vigiarSintese(this@PhononSynthService)
            motor.comecar(paraReproducao)
            return try {
                trava.withLock { comPrioridadeDeSintese { sintetizarNoMotor(text, voiceId, outPath) } }
                ""
            } catch (error: ErroDeSintesePhonon) {
                error.message ?: MENSAGEM_ERRO_GENERICO
            } catch (error: Throwable) {
                Log.e(TAG, "Phonon synthesis failed (voice=$voiceId): ${error.message}", error)
                // Erro nativo ou de JNA: o modelo pode ter ficado inconsistente; a próxima síntese carrega de novo.
                trava.withLock { descartarModelo() }
                error.message ?: error.javaClass.simpleName
            } finally {
                cancelarVigia()
                motor.terminar()
                if (activeCalls.decrementAndGet() == 0) {
                    trava.withLock {
                        if (modelo != null) scheduleIdleRelease()
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    // Android 15+: limite de tempo do dataSync atingido. Sai do primeiro plano sem parar o serviço.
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

    /** Sintetiza no motor (chamar com [trava]). Erros esperados saem como [ErroDeSintesePhonon]. */
    @Suppress("ThrowsCount")
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String) {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = null
        val spec = PhononVozes.spec(voiceId) ?: throw ErroDeSintesePhonon("voz Phonon não reconhecida: $voiceId")
        if (!PhononModelManager.isReady(this)) throw ErroDeSintesePhonon("pacote Phonon não está instalado")
        val output = File(outPath)
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            // Nada falável no trecho (ex.: "***"): um silêncio curto no lugar do áudio, sem carregar o modelo.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
            return
        }
        val motorAtivo = garantirModelo()
        configurar(motorAtivo, spec)
        val partes = ArrayList<FloatArray>()
        motorAtivo.speak(text) { pcm ->
            partes += pcm
            true
        }
        val juntado = concatenar(partes)
        if (juntado.isEmpty()) throw ErroDeSintesePhonon("o Phonon não gerou áudio válido")
        escreverWav16BitMono(juntado, PhononVozes.SAMPLE_RATE, output)
        conferirSaida(output)
    }

    private fun garantirModelo(): PhononNative {
        modelo?.let { return it }
        val novo = PhononNative(PhononModelManager.pastaDoModelo(this).absolutePath, IDIOMA_INICIAL)
        // Semente fixa: a mesma frase sai igual de uma síntese para outra. Vale até ser trocada.
        novo.setSeed(SEMENTE)
        modelo = novo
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
            throw ErroDeSintesePhonon("WAV Phonon inválido (size=${output.length()})")
        }
    }

    private fun concatenar(partes: List<FloatArray>): FloatArray {
        val saida = FloatArray(partes.sumOf { it.size })
        var posicao = 0
        for (parte in partes) {
            parte.copyInto(saida, posicao)
            posicao += parte.size
        }
        return saida
    }

    private fun descartarModelo() {
        runCatching { modelo?.close() }
        modelo = null
        idiomaAtual = null
        vozAtual = null
    }

    private fun scheduleIdleRelease() {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = Runnable {
            // Roda na main thread do serviço: nunca espera a trava (risco de ANR) nem libera o motor em uso;
            // com síntese em andamento, o fim dela reagenda a liberação.
            trava.liberarSeLivre(activeCalls) {
                descartarModelo()
                idleRelease = null
                Log.i(TAG, "Modelo Phonon ocioso liberado para devolver memória")
            }
        }.also { mainHandler.postDelayed(it, IDLE_RELEASE_DELAY_MS) }
    }

    private companion object {
        const val TAG = "PhononSynthService"
        const val NOTIFICATION_ID = 2005
        const val MIN_AUDIO_BYTES = 500L
        const val IDIOMA_INICIAL = "pt"
        const val SEMENTE = 0L
        const val SILENCIO_MS = 400
        const val MENSAGEM_ERRO_GENERICO = "erro na síntese Phonon"
        const val IDLE_RELEASE_DELAY_MS = 5 * 60_000L
    }
}

/** Erro esperado da síntese: a mensagem vai ao cliente como texto de erro. */
private class ErroDeSintesePhonon(mensagem: String) : Exception(mensagem)
