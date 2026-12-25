package com.jonjonesbr.audiobookgen.service

import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.PythonTtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal data class PrefetchedAudio(
    val path: String,
    val voice: String,
    val speedPct: Int,
    val textHash: Int
)

/**
 * Prefetch de parágrafos inteiros (motores Android, ONNX legado e online como Edge/Gemini):
 * mantém um cache em memória com uma janela adaptativa à frente da leitura atual.
 *
 * Saiu do [GuidedPlayerManager]; ele continua dono da lista de parágrafos e das preferências
 * efetivas, entregues via [Callbacks].
 */
@Suppress("TooManyFunctions")
internal class PrefetchDeParagrafos(
    private val coroutineScope: CoroutineScope,
    private val callbacks: Callbacks
) {
    private companion object {
        const val TAG = "PrefetchDeParagrafos"
        // Motores TTS Android de terceiros costumam ser mais frágeis sob rajada de chamadas
        // consecutivas — janela de prefetch mais rasa e uma pausa entre elas dá folga a eles.
        const val PREFETCH_COUNT_ANDROID = 3
        const val PAUSA_ENTRE_PREFETCH_ANDROID_MS = 300L
        const val PREFETCH_COUNT_ONNX = 5
        const val PREFETCH_COUNT_ONLINE = 6
    }

    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val vozEMotorAtuais: () -> Pair<String, String>,
        val ritmoAtual: () -> Int,
        val usaPipelineDeOracoes: (motorEfetivo: String) -> Boolean,
        val criarSintetizador: (motorEfetivo: String) -> TtsSynthesizer,
        val planoDoParagrafo: (indice: Int, vozNarrador: String) -> List<VoiceAssignedSegment>? = { _, _ -> null }
    )

    private data class ContextoPrefetch(
        val voz: String,
        val ritmo: Int,
        val motorEfetivo: String,
        val synthesizer: TtsSynthesizer
    )

    private val mutex = Mutex()
    private var job: Job? = null

    // ConcurrentHashMap: play() lê e limpar()/removerOnde() limpam fora do mutex,
    // enquanto agendar() escreve em thread de IO dentro do mutex.
    private val cache = ConcurrentHashMap<Int, PrefetchedAudio>()

    @Suppress("TooGenericExceptionCaught")
    fun agendar(index: Int) {
        val paragrafosAtuais = callbacks.paragrafos()
        if (paragrafosAtuais.isEmpty() || index !in paragrafosAtuais.indices) return

        val (vozPrefetch, motorPrefetch) = callbacks.vozEMotorAtuais()
        val motorEfetivoPrefetch = VoiceCatalog.effectiveEngine(vozPrefetch, motorPrefetch)
        // Motores de oração tocam em pipeline dentro do parágrafo: prefetch de parágrafo inteiro
        // ocuparia o processo isolado por dezenas de segundos.
        if (callbacks.usaPipelineDeOracoes(motorEfetivoPrefetch)) return

        // Cancela o prefetch anterior (se ainda em andamento) para não empilhar sínteses
        // de índices já obsoletos quando o usuário troca de parágrafo rapidamente.
        job?.cancel()
        job = coroutineScope.launch {
            mutex.withLock {
                try {
                    val lista = callbacks.paragrafos()
                    if (lista.isEmpty() || index !in lista.indices) return@withLock

                    val ritmo = callbacks.ritmoAtual()
                    val (voz, motor) = callbacks.vozEMotorAtuais()
                    val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
                    val synthesizer = callbacks.criarSintetizador(motorEfetivo)

                    val prefetchCount = when (motorEfetivo) {
                        "onnx" -> PREFETCH_COUNT_ONNX
                        "android" -> PREFETCH_COUNT_ANDROID
                        else -> PREFETCH_COUNT_ONLINE
                    }
                    val lastIndex = minOf(index + prefetchCount - 1, lista.lastIndex)

                    val contexto = ContextoPrefetch(voz, ritmo, motorEfetivo, synthesizer)
                    executarJanela(lista, index..lastIndex, contexto)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Prefetch failed for paragraph $index", e)
                    CrashLogWriter.log(e, "prefetch", "index=$index")
                }
            }
        }
    }

    fun cancelar() {
        job?.cancel()
        job = null
    }

    fun limpar() {
        cache.clear()
    }

    fun cancelarELimpar() {
        cancelar()
        limpar()
    }

    fun ativo(): Boolean = job?.isActive == true

    fun obter(index: Int): PrefetchedAudio? = cache[index]

    fun buscar(index: Int, voz: String, ritmo: Int, textHash: Int): PrefetchedAudio? =
        cache[index]?.takeIf { it.voice == voz && it.speedPct == ritmo && it.textHash == textHash }

    fun registrar(index: Int, audio: PrefetchedAudio) {
        cache[index] = audio
    }

    fun removerOnde(descartar: (Int, PrefetchedAudio) -> Boolean) {
        cache.filter { (chave, valor) -> descartar(chave, valor) }.keys.forEach { cache.remove(it) }
    }

    fun indices(): Set<Int> = cache.keys.toSet()

    private suspend fun executarJanela(
        lista: List<Paragrafo>,
        range: IntRange,
        ctx: ContextoPrefetch
    ) {
        withContext(Dispatchers.IO) {
            if (ctx.motorEfetivo == MotorTts.EDGE.id) {
                val limiteLocal = Semaphore(PythonTtsSynthesizer.CONCORRENCIA_EDGE_GUIADA)
                coroutineScope {
                    for (prefetchIndex in range) {
                        val paragraphText = lista[prefetchIndex].texto
                        launch {
                            limiteLocal.withPermit {
                                ensureActive()
                                sintetizarItem(prefetchIndex, paragraphText, ctx)
                            }
                        }
                    }
                }
            } else {
                for (prefetchIndex in range) {
                    ensureActive()
                    sintetizarItem(prefetchIndex, lista[prefetchIndex].texto, ctx)
                    if (ctx.motorEfetivo == "android") delay(PAUSA_ENTRE_PREFETCH_ANDROID_MS)
                }
            }
        }
    }

    private fun resolverVozAlvo(prefetchIndex: Int, ctx: ContextoPrefetch): String? {
        val plano = callbacks.planoDoParagrafo(prefetchIndex, ctx.voz)
        return when {
            plano == null -> ctx.voz
            plano.size > 1 -> null
            else -> plano[0].voiceId.takeIf {
                VoiceCatalog.effectiveEngine(it, ctx.motorEfetivo) == ctx.motorEfetivo
            }
        }
    }

    private suspend fun sintetizarItem(
        prefetchIndex: Int,
        paragraphText: String,
        ctx: ContextoPrefetch
    ) {
        val vozAlvo = resolverVozAlvo(prefetchIndex, ctx) ?: return
        val textHash = paragraphText.hashCode()
        if (buscar(prefetchIndex, vozAlvo, ctx.ritmo, textHash) != null) return

        Log.d(TAG, "Prefetching paragraph $prefetchIndex...")
        val path = ctx.synthesizer.synthesize(paragraphText, vozAlvo, ctx.ritmo)
        if (path != null) {
            registrar(prefetchIndex, PrefetchedAudio(path, vozAlvo, ctx.ritmo, textHash))
            Log.d(TAG, "Prefetch successful for paragraph $prefetchIndex: $path")
        } else {
            val motivo = ctx.synthesizer.ultimoErro() ?: "motivo desconhecido"
            val msg = "Falha ao sintetizar: index=$prefetchIndex, voz=$vozAlvo, " +
                "motor=${ctx.motorEfetivo}, motivo=$motivo"
            CrashLogWriter.log(null, "prefetch", msg)
        }
    }
}
