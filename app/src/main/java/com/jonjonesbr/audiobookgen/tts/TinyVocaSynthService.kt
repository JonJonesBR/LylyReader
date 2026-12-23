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
 * Motor Tiny-Voca (ONNX Runtime; espeak-ng no Haple, dizione-ptbr no SemFence) hospedado no processo
 * `:tinyvoca`, fora da UI e do player.
 */
@Suppress("TooManyFunctions") // espelha o ParadeeSynthService (ciclo de vida + síntese em um só serviço)
class TinyVocaSynthService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trava = ReentrantLock()
    private val activeCalls = AtomicInteger(0)

    // Uma sessão ONNX por pacote, em ordem de uso (LRU): passando de MAX_SESSOES, a menos usada é fechada.
    private val sessoes = LinkedHashMap<String, Long>(CAPACIDADE_INICIAL, FATOR_DE_CARGA, true)
    private var idleRelease: Runnable? = null

    // Léxico e tabela do dizione-ptbr: lidos uma vez (lazy), só quando uma voz SemFence é usada.
    private val dizione: DizionePtbr by lazy {
        DizionePtbr(
            { assets.open("dizione-ptbr/lexicon.tsv") },
            { assets.open("dizione-ptbr/open_table.json") },
        )
    }

    private val motor = PrimeiroPlanoDoMotor(this, NOTIFICATION_ID)

    private val binder = object : ITinyVocaSynthService.Stub() {
        @Suppress("TooGenericExceptionCaught")
        override fun synthesize(
            text: String,
            voiceId: String,
            outPath: String,
            speed: Float,
            paraReproducao: Boolean
        ): String {
            activeCalls.incrementAndGet()
            val cancelarVigia = vigiarSintese(this@TinyVocaSynthService)
            motor.comecar(paraReproducao)
            return try {
                trava.withLock { comPrioridadeDeSintese { sintetizarNoMotor(text, voiceId, outPath, speed) } }
                ""
            } catch (error: ErroDeSinteseTinyVoca) {
                error.message.orEmpty()
            } catch (error: Throwable) {
                Log.e(TAG, "Tiny-Voca synthesis failed (voice=$voiceId): ${error.message}", error)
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

    // Android 15+: limite de tempo do dataSync atingido. Sai do primeiro plano sem parar o serviço.
    override fun onTimeout(startId: Int, fgsType: Int) {
        motor.aoTimeout()
    }

    override fun onDestroy() {
        motor.encerrar()
        idleRelease?.let(mainHandler::removeCallbacks)
        trava.withLock {
            sessoes.values.forEach { NativeTinyVoca.fecharSessao(it) }
            sessoes.clear()
            idleRelease = null
        }
        super.onDestroy()
    }

    /** Sintetiza no motor (chamar com [trava]). Erros esperados saem como [ErroDeSinteseTinyVoca]. */
    private fun sintetizarNoMotor(text: String, voiceId: String, outPath: String, speed: Float) {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = null
        val spec = TinyVocaVozes.spec(voiceId)
            ?: throw ErroDeSinteseTinyVoca("voz Tiny-Voca não reconhecida: $voiceId")
        val pacote = TinyVocaVozes.pacote(spec.pacoteId)
            ?.takeIf { TinyVocaModelManager.isReady(this, it.id) }
            ?: throw ErroDeSinteseTinyVoca("pacote Tiny-Voca ausente ou não instalado")
        if (pacote.usaEspeak) iniciarEspeak()

        val velocidade = speed.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)
        val output = File(outPath)
        output.parentFile?.mkdirs()
        val audios = dividirParaByom(text).mapNotNull { frase -> sintetizarFrase(pacote, spec, frase, velocidade) }
        if (audios.isEmpty()) {
            // Nada falável no trecho: um silêncio curto no lugar do áudio.
            output.writeBytes(SilentWav.bytes(SILENCIO_MS))
        } else {
            val juntado = ParadeeTokens.juntarComPausa(
                audios, List(audios.size) { PAUSA_ENTRE_FRASES_MS }, TinyVocaVozes.SAMPLE_RATE
            )
            escreverWav16BitMono(limitarPico(juntado), TinyVocaVozes.SAMPLE_RATE, output)
        }
        conferirSaida(output)
    }

    private fun iniciarEspeak() {
        val dadosEspeak = EspeakDados.garantir(this)
        val erro = NativeTinyVoca.espeakIniciar(dadosEspeak.absolutePath, VOZ_ESPEAK)
        if (erro.isNotEmpty()) throw ErroDeSinteseTinyVoca(erro)
    }

    /** Sintetiza uma frase; devolve null se ela não tem o que pronunciar. */
    private fun sintetizarFrase(
        pacote: TinyVocaVozes.Pacote,
        spec: TinyVocaVozes.Spec,
        frase: String,
        velocidade: Float
    ): FloatArray? {
        val (ids, acento) = (if (pacote.usaEspeak) sequenciaHaple(frase) else sequenciaSemFence(frase))
            ?: return null
        val handle = sessoes[pacote.id] ?: criarSessao(pacote)
        return NativeTinyVoca.sintetizar(handle, ids, acento, spec.indiceVoz, velocidade)
            ?: throw ErroDeSinteseTinyVoca("o Tiny-Voca não gerou áudio válido")
    }

    private fun sequenciaHaple(frase: String): Pair<LongArray, LongArray>? {
        val pecas = TinyVocaHapleTokens.fatiar(TinyVocaHapleTokens.normalizarPontuacao(frase)).mapNotNull { p ->
            when (p) {
                is TinyVocaHapleTokens.Peca.Pontuacao -> TinyVocaHapleTokens.PecaTokenizacao.Pontuacao(p.simbolo)
                is TinyVocaHapleTokens.Peca.Texto -> {
                    val saida = NativeTinyVoca.espeakFonemasSeparados(p.texto.toByteArray(Charsets.UTF_8))
                        ?.toString(Charsets.UTF_8) ?: return@mapNotNull null
                    TinyVocaHapleTokens.PecaTokenizacao.Palavras(TinyVocaHapleTokens.parseEspeak(saida))
                }
            }
        }
        return TinyVocaHapleTokens.tokenizar(pecas)?.let { it.ids to it.stress }
    }

    @Suppress("SwallowedException")
    private fun sequenciaSemFence(frase: String): Pair<LongArray, LongArray>? =
        try {
            dizione.phonemize(frase).let { it.ids to it.tonica }
        } catch (e: NadaParaPronunciar) {
            null
        }

    /** Só reduz o volume se o pico passar de [PICO_MAXIMO] (limit_peak); áudio mais baixo fica como está. */
    private fun limitarPico(audio: FloatArray): FloatArray {
        val pico = audio.maxOfOrNull { abs(it) } ?: 0f
        if (pico <= PICO_MAXIMO) return audio
        val ganho = PICO_MAXIMO / pico
        return FloatArray(audio.size) { audio[it] * ganho }
    }

    private fun conferirSaida(output: File) {
        if (!output.isFile || output.length() < MIN_AUDIO_BYTES) {
            output.delete()
            throw ErroDeSinteseTinyVoca("WAV Tiny-Voca inválido (size=${output.length()})")
        }
    }

    private fun criarSessao(pacote: TinyVocaVozes.Pacote): Long {
        val modelo = TinyVocaModelManager.modelo(this, pacote)
        val handle = NativeTinyVoca.criarSessao(modelo.absolutePath, THREADS)
        if (handle == 0L) throw ErroDeSinteseTinyVoca("não foi possível criar a sessão do modelo Tiny-Voca")
        sessoes[pacote.id] = handle
        while (sessoes.size > MAX_SESSOES) {
            val maisAntiga = sessoes.keys.first()
            NativeTinyVoca.fecharSessao(sessoes.remove(maisAntiga) ?: 0L)
        }
        return handle
    }

    private fun scheduleIdleRelease() {
        idleRelease?.let(mainHandler::removeCallbacks)
        idleRelease = Runnable {
            // Roda na main thread do serviço: nunca espera a trava (risco de ANR) nem libera o motor em uso;
            // com síntese em andamento, o fim dela reagenda a liberação.
            trava.liberarSeLivre(activeCalls) {
                sessoes.values.forEach { NativeTinyVoca.fecharSessao(it) }
                sessoes.clear()
                idleRelease = null
                Log.i(TAG, "Sessões Tiny-Voca ociosas liberadas para devolver memória")
            }
        }.also { mainHandler.postDelayed(it, IDLE_RELEASE_DELAY_MS) }
    }

    private companion object {
        const val TAG = "TinyVocaSynthService"
        const val NOTIFICATION_ID = 2006
        const val VOZ_ESPEAK = "pt-br"
        const val MIN_AUDIO_BYTES = 500L
        const val MAX_SESSOES = 2
        const val CAPACIDADE_INICIAL = 16
        const val FATOR_DE_CARGA = 0.75f
        const val THREADS = 2
        const val SILENCIO_MS = 400
        const val PAUSA_ENTRE_FRASES_MS = 250
        const val PICO_MAXIMO = 0.99f
        const val VELOCIDADE_MIN = 0.5f
        const val VELOCIDADE_MAX = 2f
        const val IDLE_RELEASE_DELAY_MS = 5 * 60_000L
    }
}

/** Erro esperado da síntese: a mensagem vai ao cliente como texto de erro. */
private class ErroDeSinteseTinyVoca(mensagem: String) : Exception(mensagem)
