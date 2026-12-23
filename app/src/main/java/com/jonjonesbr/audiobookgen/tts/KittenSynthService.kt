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
import kotlin.math.abs

/**
 * Motor KittenTTS 2 (ONNX Runtime + espeak-ng 1.52) hospedado no processo `:kitten`,
 * fora da UI e do player.
 */
@Suppress("TooManyFunctions") // espelha o TinyVocaSynthService (ciclo de vida + síntese em um só serviço)
class KittenSynthService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trava = ReentrantLock()
    private val activeCalls = AtomicInteger(0)

    private val sessoes = LinkedHashMap<String, Long>(CAPACIDADE_INICIAL, FATOR_DE_CARGA, true)
    private val vocabs = HashMap<String, Map<Char, Long>>()
    private val estilos = HashMap<String, Pair<FloatArray, Int>>()
    private var vozEspeakAtual: String? = null

    private var idleRelease: Runnable? = null
    private val motor = PrimeiroPlanoDoMotor(this, NOTIFICATION_ID)

    private val binder = object : IKittenSynthService.Stub() {
        @Suppress("TooGenericExceptionCaught")
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            speed: Float,
            paraReproducao: Boolean,
        ): String {
            activeCalls.incrementAndGet()
            val cancelarVigia = vigiarSintese(this@KittenSynthService)
            motor.comecar(paraReproducao)
            return try {
                trava.withLock { comPrioridadeDeSintese { sintetizarNoMotor(text, voiceId, outPath, speed) } }
                ""
            } catch (error: ErroDeSinteseKitten) {
                error.message.orEmpty()
            } catch (error: Throwable) {
                Log.e(TAG, "KittenTTS 2 synthesis failed (voice=$voiceId): ${error.message}", error)
                error.message ?: error.javaClass.simpleName
            } finally {
                cancelarVigia()
                motor.terminar()
                if (activeCalls.decrementAndGet() == 0) {
                    trava.withLock {
                        if (sessoes.isNotEmpty()) scheduleIdleRelease()
                    }
                }
            }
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
            sessoes.values.forEach { NativeKitten.fecharSessao(it) }
            sessoes.clear()
            vocabs.clear()
            estilos.clear()
            idleRelease = null
        }
        super.onDestroy()
    }

    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String, speed: Float) {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = null
        val spec = KittenVozes.spec(voiceId)
            ?: throw ErroDeSinteseKitten("voz KittenTTS 2 não reconhecida: $voiceId")
        val pacote = KittenVozes.pacote(spec.pacoteId)
            ?.takeIf { KittenModelManager.isReady(this, it.id) }
            ?: throw ErroDeSinteseKitten("pacote KittenTTS 2 ausente ou não instalado")

        iniciarEspeak(spec.vozEspeak)
        val vocab = vocabs.getOrPut(pacote.id) {
            val arq = KittenModelManager.arquivo(this, pacote, ARQUIVO_VOCAB)
            KittenTokens.lerVocab(arq.readText(Charsets.UTF_8))
        }
        val chaveEstilo = "${pacote.id}:${spec.chaveVoz}:${spec.arquivoVozes}"
        val (dadosEstilo, nLinhas) = estilos.getOrPut(chaveEstilo) {
            val npz = KittenModelManager.arquivo(this, pacote, spec.arquivoVozes)
            KittenVozesNpz.carregarEstilo(npz, spec.chaveVoz)
        }

        val velocidade = speed.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        val frases = dividirParaByom(text)
        val audios = frases.mapIndexedNotNull { idx, frase ->
            sintetizarFrase(pacote, vocab, dadosEstilo, nLinhas, frase, velocidade, manterInicio = idx == 0)
        }
        if (audios.isEmpty()) {
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
        } else {
            val juntado = ParadeeTokens.juntarComPausa(
                audios, List(audios.size) { KittenTokens.PAUSA_ENTRE_FRASES_MS }, KittenVozes.SAMPLE_RATE,
            )
            escreverWav16BitMono(limitarPico(juntado), KittenVozes.SAMPLE_RATE, output)
        }
        conferirSaida(output)
    }

    private fun iniciarEspeak(vozEspeak: String) {
        if (vozEspeakAtual == vozEspeak) return
        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeKitten.espeakIniciar(dadosEspeak.absolutePath, vozEspeak)
        if (erro.isNotEmpty()) throw ErroDeSinteseKitten(erro)
        vozEspeakAtual = vozEspeak
    }

    @Suppress("LongParameterList")
    private fun sintetizarFrase(
        pacote: KittenVozes.Pacote,
        vocab: Map<Char, Long>,
        dadosEstilo: FloatArray,
        nLinhas: Int,
        frase: String,
        velocidade: Float,
        manterInicio: Boolean,
    ): FloatArray? {
        val norm = KittenTokens.fonemizarPreservandoPontuacao(frase) { trecho ->
            NativeKitten.espeakFonemas(trecho.toByteArray(Charsets.UTF_8))
                ?.toString(Charsets.UTF_8).orEmpty()
        }
        val ids = KittenTokens.tokenizar(norm, vocab) ?: return null
        val styleIdx = KittenTokens.indiceEstilo(ids.size, nLinhas)
        val style = KittenVozesNpz.extrairLinha(dadosEstilo, styleIdx)
        val handle = sessoes[pacote.id] ?: criarSessao(pacote)
        return NativeKitten.sintetizar(handle, ids, style, velocidade, manterInicio)
            ?: throw ErroDeSinteseKitten("o KittenTTS 2 não gerou áudio válido")
    }

    private fun limitarPico(audio: FloatArray): FloatArray {
        val pico = audio.maxOfOrNull { abs(it) } ?: 0f
        if (pico <= PICO_MAXIMO) return audio
        val ganho = PICO_MAXIMO / pico
        return FloatArray(audio.size) { audio[it] * ganho }
    }

    private fun conferirSaida(output: File) {
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            throw ErroDeSinteseKitten("WAV KittenTTS 2 inválido (size=${output.length()})")
        }
    }

    private fun criarSessao(pacote: KittenVozes.Pacote): Long {
        val modelo = KittenModelManager.modelo(this, pacote)
        val handle = NativeKitten.criarSessaoOpcoes(
            modelo.absolutePath, pacote.threads, usarXnnpack = false, usarArena = pacote.usarArena,
        )
        if (handle == 0L) throw ErroDeSinteseKitten("não foi possível criar a sessão do modelo KittenTTS 2")
        sessoes[pacote.id] = handle
        while (sessoes.size > MAX_SESSOES) {
            val maisAntiga = sessoes.keys.first()
            NativeKitten.fecharSessao(sessoes.remove(maisAntiga) ?: 0L)
        }
        return handle
    }

    private fun scheduleIdleRelease() {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = Runnable {
            // Roda na main thread do serviço: nunca espera a trava (risco de ANR) nem libera o motor em uso;
            // com síntese em andamento, o fim dela reagenda a liberação.
            trava.liberarSeLivre(activeCalls) {
                sessoes.values.forEach { NativeKitten.fecharSessao(it) }
                sessoes.clear()
                vocabs.clear()
                estilos.clear()
                idleRelease = null
                Log.i(TAG, "Sessões KittenTTS 2 ociosas liberadas para devolver memória")
            }
        }.also { mainHandler.postDelayed(it, IDLE_RELEASE_DELAY_MS) }
    }

    private companion object {
        const val TAG = "KittenSynthService"
        const val NOTIFICATION_ID = 2007
        const val ARQUIVO_VOCAB = "vocab.json"
        const val MIN_AUDIO_BYTES = 500L
        const val MAX_SESSOES = 2
        const val CAPACIDADE_INICIAL = 16
        const val FATOR_DE_CARGA = 0.75f
        const val SILENCIO_MS = 400
        const val PICO_MAXIMO = 0.99f
        const val VELOCIDADE_MIN = 0.5f
        const val VELOCIDADE_MAX = 2f
        const val IDLE_RELEASE_DELAY_MS = 5 * 60_000L
    }
}

private class ErroDeSinteseKitten(mensagem: String) : Exception(mensagem)
