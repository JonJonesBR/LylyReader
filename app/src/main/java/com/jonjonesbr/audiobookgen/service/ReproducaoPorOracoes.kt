package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.EstimativaDeAtraso
import com.jonjonesbr.audiobookgen.domain.OfflineSpeakerAttributor
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.ehVozSupertonicV3
import com.jonjonesbr.audiobookgen.tts.TrechosSupertonic
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** "Entonação contínua": até quanto juntar frases (o mesmo limite por chamada do Supertonic). */
private const val TETO_ENTONACAO_CONTINUA = TrechosSupertonic.MAX_CHARS

internal data class PedidoPorOracoes(
    val oracoes: List<OracaoGuia>,
    val paragraphText: String,
    val voz: String,
    val ritmo: Int,
    val speedVal: Float,
    val synthesizer: TtsSynthesizer,
    // A reserva e o gatilho usam a mesma velocidade durante todo o parágrafo.
    val velocidadeDaReserva: Float = speedVal
)

internal data class UnidadeParaReproduzir(
    val oracao: OracaoGuia,
    val arquivo: File,
    val speedVal: Float,
    val partesDasFalas: List<OfflineSpeakerAttributor.ParagraphPart>?,
    val totalDasOracoes: Int
)

internal data class ResultadoDaUnidade(
    val velocidadeAplicada: Float,
    val tocouMs: Long,
    val medicaoValida: Boolean
)

/**
 * Unidades de fala do parágrafo no modo oração. Com a entonação contínua
 * (Supertonic e Pocket, em qualquer ritmo), frases seguidas vão juntas até [TETO_ENTONACAO_CONTINUA]: o motor dá a
 * entonação do trecho todo, em vez de "fechar" a voz em cada ponto. Kokoro fica de fora (mais lento
 * que a fala: unidades maiores atrasariam).
 * O agrupamento é decidido quando o parágrafo é preparado: uma troca de estilo vale só para os não preparados.
 */
internal fun oracoesDoParagrafo(texto: String, voz: String): List<OracaoGuia> {
    val oracoes = DivisorDeOracoes.dividirEmOracoes(texto)
    val continua = voz.startsWith("supertonic-") || voz.startsWith("pocket-") || voz.startsWith("phonon-")
    val agrupadas = if (continua) {
        DivisorDeOracoes.agruparOracoesCurta(oracoes, TETO_ENTONACAO_CONTINUA, TETO_ENTONACAO_CONTINUA)
    } else {
        DivisorDeOracoes.agruparOracoesCurta(oracoes)
    }
    // Supertonic: frase longa vira partes de até MAX_CHARS, para a síntese à frente não esperar a frase toda.
    // A V3 cortava em 90, o que punha pausas no meio de frases sem vírgula; agora usa o mesmo teto da V2.
    return if (voz.startsWith("supertonic-")) {
        val partes = DivisorDeOracoes.partirLongas(agrupadas, TrechosSupertonic.MAX_CHARS)
        if (ehVozSupertonicV3(voz)) TrechosSupertonic.marcarContinuacoes(partes) else partes
    } else {
        agrupadas
    }
}

/** Medidas de uma oração tocada, para o diagnóstico do APK de teste. */
private data class AmostraDeOracao(
    val posicao: String,
    val chars: Int,
    val origem: String,
    val esperaMs: Long,
    val tocouMs: Long,
    val velocidade: Float
)

/** Atraso medido numa unidade, a estimativa usada e a pausa efetiva depois do desconto (para o diagnóstico). */
private data class PausaMedida(
    val atrasoMs: Long?,
    val atrasoEstimadoMs: Long,
    val pausaMs: Int,
    val duracaoMs: Long?
)

private data class AudioResolvido(val arquivo: File, val origem: String, val esperaMs: Long)

private class EstadoOracoes {
    // Posição da oração → job de síntese em andamento. Suporta janela de profundidade 2 (2
    // sínteses concorrentes no :sherpa). Só é lido/escrito no coroutineScope (Main).
    val pendingJobs = mutableMapOf<Int, Job>()

    // Cache descartável das orações do parágrafo corrente.
    val cache = ConcurrentHashMap<Int, PrefetchedAudio>()

    // Atraso que o player impõe a cada unidade (ver EstimativaDeAtraso). Não persiste: zera só em stop().
    val atrasoDoPlayer = EstimativaDeAtraso()
    var intervalo: IntervaloDeNarracao? = null
}

private class AmbienteDeOracoes(
    val context: Context,
    val scope: CoroutineScope,
    val callbacks: ReproducaoPorOracoes.Callbacks,
    val estado: EstadoOracoes,
    val tag: String,
    val nsPorMs: Long
)

/**
 * Toca um parágrafo como sequência de orações sintetizadas em pipeline (com janela de prefetch
 * à frente e handoff antecipado para o próximo parágrafo).
 *
 * Contrato com a UI: o estado (índice, destaque, "N de M") avança apenas quando o PARÁGRAFO
 * inteiro termina — a divisão em orações é só de síntese/playback.
 */
internal class ReproducaoPorOracoes(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val callbacks: Callbacks
) {
    private companion object {
        const val TAG = "ReproducaoPorOracoes"
        // Duas vagas no Sherpa. Na Supertonic 3 a fila é serial e pode crescer para frases curtas.
        const val PROFUNDIDADE_PREFETCH_ORACOES = 2
        // Quantas orações ANTES da última o handoff pro próximo parágrafo é disparado — 2 dá ~2
        // orações de folga extra de parede pro kokoro/onnx/Pocket sintetizarem a virada antes do
        // parágrafo atual acabar, sem disputar demais pelo Semaphore(2) do :sherpa com o prefetch
        // dentro do próprio parágrafo.
        const val LEAD_ORACOES_PROXIMO_PARAGRAFO = 2
        const val NS_POR_MS_DIAGNOSTICO = 1_000_000L
    }

    @Suppress("LongParameterList")
    class Callbacks(
        val geracaoAtual: () -> Int,
        val comandos: () -> Long,
        val indiceAtual: () -> Int,
        val multiplicadorVelocidade: () -> Float,
        val profundidadePrefetch: (padraoDoMotor: Int) -> Int,
        val entrarModoOracoes: (paragrafoChars: Int) -> Unit,
        val sairModoOracoes: (minhaGeracao: Int) -> Unit,
        val partesParaTomDasFalas: (paragrafo: String) -> List<OfflineSpeakerAttributor.ParagraphPart>?,
        val agendarProximoParagrafo: (voz: String, ritmo: Int, synthesizer: TtsSynthesizer) -> Unit,
        val reproduzirUnidade: suspend (UnidadeParaReproduzir, () -> Unit) -> ResultadoDaUnidade?,
        val aoIniciarPrimeiraOracao: (speedVal: Float, origemDoAudio: String) -> Unit,
        val pausaDepoisDe: (textoTrecho: String, textoParagrafo: String, ultimo: Boolean, speedVal: Float) -> Int,
        val motorPlayerEmUso: () -> String?,
        val aguardarRetomada: suspend () -> Unit,
        val publicarErro: (mensagem: String) -> Unit,
        val aoConcluirParagrafo: () -> Unit
    )

    private val estado = EstadoOracoes()
    private val ambiente = AmbienteDeOracoes(
        context, coroutineScope, callbacks, estado, TAG, NS_POR_MS_DIAGNOSTICO
    )

    suspend fun tocar(pedido: PedidoPorOracoes) {
        currentCoroutineContext().ensureActive()
        val minhaGeracao = callbacks.geracaoAtual()
        estado.intervalo = null
        callbacks.entrarModoOracoes(pedido.paragraphText.length.coerceAtLeast(1))
        val partesDasFalas = callbacks.partesParaTomDasFalas(pedido.paragraphText)
        // Posições das orações são reais no parágrafo (com os espaços): o total é onde a última termina.
        val totalDasOracoes = pedido.oracoes.lastOrNull()
            ?.let { it.charsAcumulados + it.texto.length }
            ?.coerceAtLeast(1) ?: 1
        val gatilho = if (ehVozSupertonicV3(pedido.voz)) {
            JanelaSupertonic.gatilhoDoProximo(pedido.oracoes, pedido.velocidadeDaReserva)
        } else {
            (pedido.oracoes.lastIndex - LEAD_ORACOES_PROXIMO_PARAGRAFO).coerceAtLeast(0)
        }
        var concluiu = true
        try {
            for (posicao in pedido.oracoes.indices) {
                currentCoroutineContext().ensureActive()
                if (!reproduzirPosicao(posicao, pedido, partesDasFalas, totalDasOracoes, gatilho)) {
                    concluiu = false
                    break
                }
            }
        } finally {
            // Só limpa se esta ainda é a reprodução corrente (evita cancelar prefetch de uma geração nova).
            if (minhaGeracao == callbacks.geracaoAtual()) {
                callbacks.sairModoOracoes(minhaGeracao)
                cancelarPendentes()
                limparCache()
            }
        }
        if (concluiu) {
            // Parágrafo concluído (todas as orações tocaram): avança como no fim do arquivo único.
            // Uma pausa do usuário durante a última pausa entre frases segura o avanço.
            callbacks.aguardarRetomada()
            callbacks.aoConcluirParagrafo()
        }
    }

    fun cancelarPendentes() {
        estado.pendingJobs.values.forEach { it.cancel() }
        estado.pendingJobs.clear()
    }

    fun limparCache() {
        estado.cache.clear()
    }

    fun registrarCache(posicao: Int, audio: PrefetchedAudio) {
        estado.cache[posicao] = audio
    }

    fun temCache(): Boolean = estado.cache.isNotEmpty()

    fun temPendentes(): Boolean = estado.pendingJobs.isNotEmpty()

    suspend fun aguardarPendentes() = aguardarFilaDeOracoes(estado.pendingJobs)

    fun zerarAtraso() {
        estado.atrasoDoPlayer.zerar()
    }

    private suspend fun reproduzirPosicao(
        posicao: Int,
        pedido: PedidoPorOracoes,
        partesDasFalas: List<OfflineSpeakerAttributor.ParagraphPart>?,
        totalDasOracoes: Int,
        gatilhoProximoParagrafo: Int
    ): Boolean {
        val oracao = pedido.oracoes[posicao]
        val resolvido = resolverAudio(ambiente, posicao, pedido)
        var tocou = false
        if (resolvido != null) {
            garantirPrefetchOracoes(posicao, pedido)
            if (posicao == gatilhoProximoParagrafo) {
                callbacks.agendarProximoParagrafo(pedido.voz, pedido.ritmo, pedido.synthesizer)
            }
            Log.d(
                TAG,
                "Playing oração $posicao/${pedido.oracoes.size} " +
                    "(parágrafo ${callbacks.indiceAtual()}): ${resolvido.arquivo.path}"
            )
            val unidade = UnidadeParaReproduzir(
                oracao = oracao,
                arquivo = resolvido.arquivo,
                speedVal = pedido.speedVal,
                partesDasFalas = partesDasFalas,
                totalDasOracoes = totalDasOracoes
            )
            val resultado = callbacks.reproduzirUnidade(unidade) {
                if (posicao == 0) callbacks.aoIniciarPrimeiraOracao(pedido.speedVal, resolvido.origem)
                else registrarIntervalo(ambiente, posicao)
            }
            if (resultado != null) {
                registrarEPausar(ambiente, posicao, pedido, resolvido, resultado)
                tocou = true
            }
        }
        return tocou
    }

    /**
     * Garante que as orações de `posicaoAtual+1` até `posicaoAtual+PROFUNDIDADE_PREFETCH_ORACOES`
     * estejam cacheadas ou com síntese já em andamento. Nunca relança um job já em voo pra mesma posição.
     */
    private fun garantirPrefetchOracoes(posicaoAtual: Int, pedido: PedidoPorOracoes) {
        val profundidade = if (ehVozSupertonicV3(pedido.voz)) {
            JanelaSupertonic.profundidade(pedido.oracoes, posicaoAtual, pedido.velocidadeDaReserva)
        } else {
            callbacks.profundidadePrefetch(PROFUNDIDADE_PREFETCH_ORACOES)
        }
        val ultimoAlvo = posicaoAtual + profundidade
        val alvosPendentes = (posicaoAtual + 1..ultimoAlvo)
            .filter { it < pedido.oracoes.size && !estado.pendingJobs.containsKey(it) }
        for (alvo in alvosPendentes) {
            val oracao = pedido.oracoes[alvo]
            if (audioEmCache(estado.cache, alvo, oracao, pedido) == null) {
                estado.pendingJobs[alvo] = lancarPrefetchOracao(ambiente, alvo, oracao, pedido)
            }
        }
    }
}

/** A fila da Main pode mudar enquanto o join está suspenso. Uma nova tentativa também tem prioridade. */
internal suspend fun aguardarFilaDeOracoes(fila: Map<Int, Job>) {
    while (true) {
        currentCoroutineContext().ensureActive()
        val pendente = fila.values.firstOrNull { it.isActive } ?: return
        pendente.join()
    }
}

/** Sintetiza a oração [alvo] em background e a registra no cache ao concluir. */
private fun lancarPrefetchOracao(
    ambiente: AmbienteDeOracoes,
    alvo: Int,
    oracao: OracaoGuia,
    pedido: PedidoPorOracoes
): Job = ambiente.scope.launch {
    try {
        sintetizarPrefetch(ambiente, alvo, oracao, pedido)
    } finally {
        // Sai da fila mesmo quando cancelada ou com erro; só tira a vaga se ela ainda é desta tarefa.
        coroutineContext[Job]?.let { esta -> ambiente.estado.pendingJobs.remove(alvo, esta) }
    }
}

private suspend fun sintetizarPrefetch(
    ambiente: AmbienteDeOracoes,
    alvo: Int,
    oracao: OracaoGuia,
    pedido: PedidoPorOracoes
) {
    // Supertonic e Pocket sintetizam uma por vez: sem esperar a anterior, a disputa pelo motor deixava a
    // oração seguinte à frente da atual.
    if (pedido.voz.startsWith("supertonic-") || pedido.voz.startsWith("pocket-") || pedido.voz.startsWith("phonon-")) {
        ambiente.estado.pendingJobs[alvo - 1]?.join()
    }
    val inicioNs = System.nanoTime()
    val path = withContext(Dispatchers.IO) {
        pedido.synthesizer.synthesize(oracao.textoParaSintese, pedido.voz, pedido.ritmo)
    }
    DiagnosticoSintese.registrar(
        ambiente.context, "guiada.prefetch",
        "paragrafo" to ambiente.callbacks.indiceAtual(), "oracao" to alvo, "chars" to oracao.texto.length,
        "ms" to (System.nanoTime() - inicioNs) / ambiente.nsPorMs, "ok" to (path != null),
        "fila" to ambiente.estado.pendingJobs.size
    )
    if (path != null) {
        ambiente.estado.cache[alvo] =
            PrefetchedAudio(path, pedido.voz, pedido.ritmo, oracao.textoParaSintese.hashCode())
        Log.d(ambiente.tag, "Prefetch oração $alvo pronta: $path")
    } else {
        val motivo = pedido.synthesizer.ultimoErro() ?: "motivo desconhecido"
        CrashLogWriter.log(
            null, "prefetch.oracoes",
            "Falha ao pré-sintetizar oração $alvo: voz=${pedido.voz}, motivo=$motivo"
        )
    }
}

private suspend fun resolverAudio(
    ambiente: AmbienteDeOracoes,
    posicao: Int,
    pedido: PedidoPorOracoes
): AudioResolvido? {
    val oracao = pedido.oracoes[posicao]
    val inicioEsperaNs = System.nanoTime()
    var audioPath = audioEmCache(ambiente.estado.cache, posicao, oracao, pedido)
    var origem = if (audioPath != null) "pronto" else "-"
    if (audioPath == null && posicao > 0) {
        // Se o prefetch da posição atual está em andamento, espera ele concluir em vez de re-sintetizar.
        ambiente.estado.pendingJobs[posicao]?.join()
        audioPath = audioEmCache(ambiente.estado.cache, posicao, oracao, pedido)
        origem = "esperou-prefetch"
    }
    if (audioPath == null) {
        audioPath = withContext(Dispatchers.IO) {
            pedido.synthesizer.synthesize(oracao.textoParaSintese, pedido.voz, pedido.ritmo)
        }
        origem = "direta"
    }
    val esperaMs = (System.nanoTime() - inicioEsperaNs) / ambiente.nsPorMs
    return validarArquivo(ambiente, posicao, pedido, audioPath)?.let { AudioResolvido(it, origem, esperaMs) }
}

private fun audioEmCache(
    cache: Map<Int, PrefetchedAudio>,
    posicao: Int,
    oracao: OracaoGuia,
    pedido: PedidoPorOracoes
): String? {
    val cached = cache[posicao] ?: return null
    val valido = cached.voice == pedido.voz &&
        cached.speedPct == pedido.ritmo &&
        cached.textHash == oracao.textoParaSintese.hashCode()
    return if (valido) cached.path else null
}

private fun validarArquivo(
    ambiente: AmbienteDeOracoes,
    posicao: Int,
    pedido: PedidoPorOracoes,
    audioPath: String?
): File? {
    var valido: File? = null
    if (audioPath == null) {
        val motivo = pedido.synthesizer.ultimoErro() ?: "motivo desconhecido"
        CrashLogWriter.log(
            null, "play.oracoes",
            "Falha ao sintetizar oração $posicao/${pedido.oracoes.size}: voz=${pedido.voz}, motivo=$motivo"
        )
        ambiente.callbacks.publicarErro(
            ambiente.context.getString(TtsErrorMapper.toUserMessageRes(motivo))
        )
    } else {
        val audioFile = File(audioPath)
        if (audioFile.exists()) {
            valido = audioFile
        } else {
            ambiente.callbacks.publicarErro(
                ambiente.context.getString(R.string.erro_arquivo_audio_nao_encontrado)
            )
        }
    }
    return valido
}

private suspend fun registrarEPausar(
    ambiente: AmbienteDeOracoes,
    posicao: Int,
    pedido: PedidoPorOracoes,
    resolvido: AudioResolvido,
    resultado: ResultadoDaUnidade
) {
    val fimNs = System.nanoTime()
    val duracaoMs = duracaoDoWavMs(resolvido.arquivo)
    val atrasoDoPlayer = ambiente.estado.atrasoDoPlayer
    // Mede o atraso do player nesta unidade (o MediaPlayer novo, o prepare, o start), se a medição for válida.
    val atrasoMs = if (resultado.medicaoValida && duracaoMs != null && resultado.velocidadeAplicada > 0f) {
        (resultado.tocouMs - (duracaoMs / resultado.velocidadeAplicada).toLong())
            .also { atrasoDoPlayer.add(it) }
    } else {
        null
    }
    // Pausa a cada ponto final — sem ela, orações consecutivas tocavam coladas. O atraso do player sai da pausa.
    val pausaPlanejada = pausaDaUnidade(
        pedido.oracoes, posicao, pedido, ambiente.callbacks
    )
    val pausa = PausaMedida(
        atrasoMs = atrasoMs,
        atrasoEstimadoMs = atrasoDoPlayer.estimativaMs(),
        pausaMs = PausasNaturais.descontar(pausaPlanejada, atrasoDoPlayer.estimativaMs()),
        duracaoMs = duracaoMs
    )
    if (DiagnosticoSintese.ativo(ambiente.context) && ehVozSupertonicV3(pedido.voz)) {
        ambiente.estado.intervalo = IntervaloDeNarracao(fimNs, ambiente.callbacks.comandos(), pausaPlanejada)
    }
    registrarOracaoNoDiagnostico(
        ambiente,
        AmostraDeOracao(
            "${posicao + 1}/${pedido.oracoes.size}",
            pedido.oracoes[posicao].texto.length,
            resolvido.origem,
            resolvido.esperaMs,
            resultado.tocouMs,
            resultado.velocidadeAplicada
        ),
        pausa
    )
    if (pausa.pausaMs > 0) delay(pausa.pausaMs.toLong())
}

/**
 * Pausa depois da unidade [posicao] do parágrafo. Entre partes de uma frase longa (a próxima é
 * continuação) vale a pausa curta de [PausasNaturais.aposContinuacao]; nas demais, a de fim de frase ou de
 * parágrafo, como antes.
 */
private fun pausaDaUnidade(
    oracoes: List<OracaoGuia>,
    posicao: Int,
    pedido: PedidoPorOracoes,
    callbacks: ReproducaoPorOracoes.Callbacks
): Int {
    if (oracoes.getOrNull(posicao + 1)?.continuacao == true) {
        return PausasNaturais.aposContinuacao(pedido.speedVal * callbacks.multiplicadorVelocidade())
    }
    return callbacks.pausaDepoisDe(
        oracoes[posicao].texto, pedido.paragraphText, posicao == oracoes.lastIndex, pedido.speedVal
    )
}

/**
 * Diagnóstico (só no APK de teste): o que cada oração custou de espera antes de tocar e se tocou na duração
 * do arquivo.
 */
private fun registrarOracaoNoDiagnostico(
    ambiente: AmbienteDeOracoes,
    amostra: AmostraDeOracao,
    pausa: PausaMedida
) {
    if (!DiagnosticoSintese.ativo(ambiente.context)) return
    val esperadoMs = pausa.duracaoMs?.takeIf { amostra.velocidade > 0f }
        ?.let { (it / amostra.velocidade).toLong() }
    DiagnosticoSintese.registrar(
        ambiente.context, "guiada.oracao",
        "paragrafo" to ambiente.callbacks.indiceAtual(),
        "oracao" to amostra.posicao,
        "chars" to amostra.chars,
        "origem" to amostra.origem,
        "espera_ms" to amostra.esperaMs,
        "tocou_ms" to amostra.tocouMs,
        "arquivo_ms" to pausa.duracaoMs,
        "esperado_ms" to esperadoMs,
        "vel" to amostra.velocidade,
        "fila" to ambiente.estado.pendingJobs.size,
        "atraso_ms" to pausa.atrasoMs,
        "atraso_estimado_ms" to pausa.atrasoEstimadoMs,
        "player" to ambiente.callbacks.motorPlayerEmUso(),
        "pausa_ms" to pausa.pausaMs
    )
}

/** Só entre orações consecutivas do mesmo parágrafo. Uma pausa manual invalida o intervalo. */
private fun registrarIntervalo(ambiente: AmbienteDeOracoes, posicao: Int) {
    val anterior = ambiente.estado.intervalo ?: return
    val intervalo = anterior.medirMs(System.nanoTime(), ambiente.callbacks.comandos()) ?: return
    DiagnosticoSintese.registrar(
        ambiente.context, "guiada.intervalo_v3",
        "paragrafo" to ambiente.callbacks.indiceAtual(),
        "oracao" to (posicao + 1),
        "intervalo_ms" to intervalo,
        "pausa_prevista_ms" to anterior.pausaMs,
        "excesso_ms" to anterior.excessoMs(intervalo)
    )
}
