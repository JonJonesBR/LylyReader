package com.jonjonesbr.audiobookgen.service

import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PlanoDeAntecipacao
import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.PythonTtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.ResultadoSintese
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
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
    private val callbacks: Callbacks,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    internal companion object {
        private const val TAG = "PrefetchDeParagrafos"
        // Motores TTS Android de terceiros costumam ser mais frágeis sob rajada de chamadas
        // consecutivas — uma pausa entre elas dá folga a eles.
        private const val PAUSA_ENTRE_PREFETCH_ANDROID_MS = 300L
        // Limita a espera na virada, preservando a saída pelo início rápido em rede lenta.
        private const val ESPERA_VIRADA_ONLINE_MS = 450L
        private const val CONCORRENCIA_AZURE_GUIADA = 3
        private const val CONCORRENCIA_OPENAI_GUIADA = 2
        private const val NS_POR_MS = 1_000_000L
        private const val MS_POR_SEGUNDO = 1_000f
        private const val PESO_RTF_ANTERIOR = 0.7f
        private const val PESO_RTF_NOVO = 0.3f
        private const val RTF_MIN = 0.02f
        private const val RTF_MAX = 5.0f
        private const val PREFIXO_TEMP_PARAGRAFO = "paragrafo_"

        /**
         * Concorrência segura para motores online com HTTP/2 ou fila paralela dedicada.
         * Gemini, OpenRouter e ElevenLabs ficam em 1 (limites estritos de cota/concorrência).
         */
        internal fun concorrenciaOnline(motorEfetivo: String): Int = when (motorEfetivo) {
            MotorTts.EDGE.id -> PythonTtsSynthesizer.CONCORRENCIA_EDGE_GUIADA
            MotorTts.AZURE.id -> CONCORRENCIA_AZURE_GUIADA
            MotorTts.OPENAI.id -> CONCORRENCIA_OPENAI_GUIADA
            else -> 1
        }
    }

    @Suppress("LongParameterList")
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val vozEMotorAtuais: () -> Pair<String, String>,
        val ritmoAtual: () -> Int,
        val usaPipelineDeOracoes: (motorEfetivo: String) -> Boolean,
        val criarSintetizador: (motorEfetivo: String) -> TtsSynthesizer,
        val planoDoParagrafo: (indice: Int, vozNarrador: String) -> List<VoiceAssignedSegment>? = { _, _ -> null },
        val modoEconomiaBateria: () -> Boolean = { false }
    )

    private data class ContextoPrefetch(
        val voz: String,
        val ritmo: Int,
        val motorEfetivo: String,
        val synthesizer: TtsSynthesizer
    )

    private data class SinteseEmAndamento(
        val voz: String,
        val ritmo: Int,
        val texto: String,
        val tarefa: Job
    )

    private val emAndamento = ConcurrentHashMap<Int, SinteseEmAndamento>()
    private val mutex = Mutex()
    private val rtfLock = Any()
    private var job: Job? = null
    @Volatile private var rtfMedido: Float? = null
    private var ultimaVozMedida: String? = null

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
                    val rtfAtual = synchronized(rtfLock) {
                        if (ultimaVozMedida != voz) {
                            ultimaVozMedida = voz
                            rtfMedido = null
                        }
                        rtfMedido
                    }
                    val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
                    val synthesizer = callbacks.criarSintetizador(motorEfetivo)

                    val prefetchCount = PlanoDeAntecipacao.profundidadePrefetchParagrafos(
                        motorEfetivo, rtfAtual, callbacks.modoEconomiaBateria()
                    )
                    val lastIndex = minOf(index + prefetchCount - 1, lista.lastIndex)
                    // Limpa incrementalmente temporários já ultrapassados (preservando o atual em index-1).
                    removerOnde { chave, _ -> chave < index - 1 || chave > lastIndex }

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

    /** Na virada automática, espera só o item já iniciado. Nunca aguarda a janela inteira. */
    suspend fun concluirNaVirada(index: Int, motor: String, voz: String, ritmo: Int, texto: String) {
        val janela = job ?: return
        val item = emAndamento[index]
        if (concorrenciaOnline(motor) > 1 && item != null && item.tarefa.isActive) {
            if (item.voz == voz && item.ritmo == ritmo && item.texto == texto) {
                withTimeoutOrNull(ESPERA_VIRADA_ONLINE_MS) { item.tarefa.join() }
            }
        }
        if (janela === job) cancelar()
    }

    fun cancelar() {
        job?.cancel()
        job = null
    }

    fun limpar() {
        val removidos = cache.values.toList()
        cache.clear()
        synchronized(rtfLock) {
            rtfMedido = null
            ultimaVozMedida = null
        }
        removidos.forEach { apagarTemporarioSeElegivel(it.path) }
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
        cache.put(index, audio)?.takeIf { it.path != audio.path }?.let { apagarTemporarioSeElegivel(it.path) }
    }

    fun removerOnde(descartar: (Int, PrefetchedAudio) -> Boolean) {
        cache.filter { (chave, valor) -> descartar(chave, valor) }.keys.forEach { chave ->
            cache.remove(chave)?.let { apagarTemporarioSeElegivel(it.path) }
        }
    }

    fun indices(): Set<Int> = cache.keys.toSet()

    private suspend fun executarJanela(
        lista: List<Paragrafo>,
        range: IntRange,
        ctx: ContextoPrefetch
    ) {
        val concorrencia = concorrenciaOnline(ctx.motorEfetivo)
        withContext(dispatcher) {
            if (concorrencia > 1) {
                val limiteLocal = Semaphore(concorrencia)
                coroutineScope {
                    for (prefetchIndex in range) {
                        val paragraphText = lista[prefetchIndex].texto
                        launch {
                            limiteLocal.withPermit {
                                ensureActive()
                                sintetizarItem(prefetchIndex, paragraphText, ctx, rastrearEmAndamento = true)
                            }
                        }
                    }
                }
            } else {
                for (prefetchIndex in range) {
                    ensureActive()
                    sintetizarItem(prefetchIndex, lista[prefetchIndex].texto, ctx, rastrearEmAndamento = false)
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
        ctx: ContextoPrefetch,
        rastrearEmAndamento: Boolean
    ) {
        val vozAlvo = resolverVozAlvo(prefetchIndex, ctx) ?: return
        val textHash = paragraphText.hashCode()
        if (buscar(prefetchIndex, vozAlvo, ctx.ritmo, textHash) != null) return

        if (rastrearEmAndamento) {
            val item = SinteseEmAndamento(vozAlvo, ctx.ritmo, paragraphText, currentCoroutineContext().job)
            emAndamento[prefetchIndex] = item
            try {
                sintetizarERegistrar(prefetchIndex, paragraphText, vozAlvo, ctx)
            } finally {
                emAndamento.remove(prefetchIndex, item)
            }
        } else {
            sintetizarERegistrar(prefetchIndex, paragraphText, vozAlvo, ctx)
        }
    }

    private suspend fun sintetizarERegistrar(
        prefetchIndex: Int,
        paragraphText: String,
        vozAlvo: String,
        ctx: ContextoPrefetch
    ) {
        Log.d(TAG, "Prefetching paragraph $prefetchIndex...")
        val inicioNs = System.nanoTime()
        val resultado = ctx.synthesizer.sintetizarComErro(paragraphText, vozAlvo, ctx.ritmo)
        val contexto = currentCoroutineContext()
        if (!contexto.isActive) {
            (resultado as? ResultadoSintese.Sucesso)?.caminho?.let(::apagarTemporarioSeElegivel)
            contexto.ensureActive()
        }
        when (resultado) {
            is ResultadoSintese.Sucesso -> {
                atualizarRtf(paragraphText.length, inicioNs)
                registrar(
                    prefetchIndex,
                    PrefetchedAudio(resultado.caminho, vozAlvo, ctx.ritmo, paragraphText.hashCode())
                )
                Log.d(TAG, "Prefetch successful for paragraph $prefetchIndex: ${resultado.caminho}")
            }
            is ResultadoSintese.Falha -> {
                val motivo = resultado.motivo ?: "motivo desconhecido"
                val msg = "Falha ao sintetizar: index=$prefetchIndex, voz=$vozAlvo, " +
                    "motor=${ctx.motorEfetivo}, motivo=$motivo"
                CrashLogWriter.log(null, "prefetch", msg)
            }
        }
    }

    private fun atualizarRtf(letras: Int, inicioNs: Long) {
        val estimadoMs = PlanoDeAntecipacao.estimarSegundosPorLetras(letras) * MS_POR_SEGUNDO
        if (estimadoMs <= 0f) return
        val sinteseMs = (System.nanoTime() - inicioNs) / NS_POR_MS
        val amostra = (sinteseMs / estimadoMs).coerceIn(RTF_MIN, RTF_MAX)
        synchronized(rtfLock) {
            val anterior = rtfMedido
            rtfMedido = if (anterior == null) amostra else anterior * PESO_RTF_ANTERIOR + amostra * PESO_RTF_NOVO
        }
    }

    /**
     * Apaga apenas arquivos temporários descartáveis (`paragrafo_*.mp3` + `.words.json`),
     * nunca tocando arquivos do TtsChunkCache (`tts_v2_*`).
     */
    private fun apagarTemporarioSeElegivel(caminho: String) {
        val arquivo = File(caminho)
        if (!arquivo.name.startsWith(PREFIXO_TEMP_PARAGRAFO)) return
        runCatching {
            if (arquivo.isFile) arquivo.delete()
            val palavras = File("$caminho.words.json")
            if (palavras.isFile) palavras.delete()
        }
    }
}
