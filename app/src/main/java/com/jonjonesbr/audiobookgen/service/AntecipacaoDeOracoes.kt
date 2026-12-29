package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PlanoDeAntecipacao
import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import com.jonjonesbr.audiobookgen.domain.lerCabecalhoWav
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "AntecipacaoDeOracoes"
private const val NS_POR_MS_DIAGNOSTICO = 1_000_000L
private const val MS_POR_SEGUNDO_DIAGNOSTICO = 1_000L
private const val BITS_POR_BYTE_DIAGNOSTICO = 8
private const val VELOCIDADE_MINIMA_ANTECIPACAO = 0.5f
private const val RITMO_BASE = 100f
private const val PESO_RTF_ANTERIOR = 0.7f
private const val PESO_RTF_NOVO = 0.3f
private const val RTF_MIN_VALIDO = 0.02f
private const val RTF_MAX_VALIDO = 5.0f
private const val DURACAO_MIN_MEDICAO_MS = 150L

/** Duração do WAV em milissegundos pelo cabeçalho; null se o arquivo não for um WAV legível. */
internal fun duracaoDoWavMs(arquivo: File): Long? = runCatching {
    RandomAccessFile(arquivo, "r").use { raf ->
        lerCabecalhoWav(raf)?.takeIf { it.taxa > 0 && it.canais > 0 }?.let {
            it.tamanhoDados * MS_POR_SEGUNDO_DIAGNOSTICO /
                (it.taxa.toLong() * it.canais * (it.bitsPorAmostra / BITS_POR_BYTE_DIAGNOSTICO))
        }
    }
}.getOrNull()

/** Parágrafo a preparar com antecedência: índice, voz, ritmo e (em multi-voz) o texto do 1º segmento. */
private data class AlvoDePreparo(
    val indice: Int,
    val voz: String,
    val ritmo: Int,
    val textoSegmento: String? = null
)

/** Contexto do narrador durante um laço de antecipação. */
private data class ContextoAntecipacao(
    val vozNarrador: String,
    val motorNarrador: String,
    val ritmo: Int,
    val synthesizer: TtsSynthesizer
)

/** Quanto já está pronto à frente do parágrafo que toca: parágrafos preparados e segundos de áudio. */
private data class SituacaoAFrente(val paragrafosProntos: Int, val segundosProntos: Float)

/** Síntese de um parágrafo em voo, com a voz e o ritmo dela (para não reaproveitar um preparo de outra voz). */
private class PreparoDeParagrafo(val voz: String, val ritmo: Int, val job: Job)

/**
 * Antecipação de parágrafos e das primeiras orações dos próximos parágrafos nos motores que usam
 * o pipeline de orações (Kokoro, Supertonic e Pocket).
 *
 * Saiu do [GuidedPlayerManager]; ele continua dono da lista de parágrafos, do estado da leitura
 * e do cache de parágrafos inteiros, acessados via [Callbacks].
 */
@Suppress("TooManyFunctions")
internal class AntecipacaoDeOracoes(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val callbacks: Callbacks
) {
    @Suppress("LongParameterList")
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val indiceAtual: () -> Int,
        val progressoAtual: () -> Float,
        val multiplicadorVelocidade: () -> Float,
        val oracoesDoParagrafo: (texto: String, voz: String) -> List<OracaoGuia>,
        val planoDoParagrafo: (indice: Int, vozNarrador: String) -> List<VoiceAssignedSegment>?,
        val aguardarOracoesPendentes: suspend () -> Unit,
        val obterParagrafoPrefetch: (indice: Int) -> PrefetchedAudio?,
        val registrarParagrafoPrefetch: (indice: Int, audio: PrefetchedAudio) -> Unit,
        val removerParagrafosPrefetchOnde: ((Int, PrefetchedAudio) -> Boolean) -> Unit,
        val modoEconomiaBateria: () -> Boolean = { false }
    )

    // Antecipação de parágrafos (Supertonic e Pocket): o laço `antecipacaoJob` anda à frente do parágrafo que
    // toca e prepara um parágrafo por vez (ver PlanoDeAntecipacao). Cada síntese é um Job por índice, em
    // `preparoPorParagrafo`, e o play() espera só o do índice que vai tocar. Só é lido/escrito na Main.
    private var antecipacaoJob: Job? = null
    private val preparoPorParagrafo = mutableMapOf<Int, PreparoDeParagrafo>()
    @Volatile private var rtfMedido: Float? = null
    private var vozUltimaMedicao: String? = null

    // 1ª e 2ª orações dos próximos parágrafos pré-sintetizadas durante a última oração do atual
    // (remove a espera de síntese na virada de parágrafo). Guardadas por índice do parágrafo;
    // validade conferida por voz, ritmo e texto na hora de usar.
    private val primeiraOracaoPorParagrafo = ConcurrentHashMap<Int, PrefetchedAudio>()
    private val segundaOracaoPorParagrafo = ConcurrentHashMap<Int, PrefetchedAudio>()

    /**
     * Gatilho do preparo do parágrafo seguinte (chamado na unidade única logo depois de tocar, e nas últimas
     * orações do parágrafo multi-unidade). Supertonic e Pocket: [garantirAntecipacao] mantém preparados os
     * próximos parágrafos até o orçamento de áudio (ver [PlanoDeAntecipacao]). Kokoro: continua preparando só o
     * próximo, com a janela de sempre.
     */
    fun agendarProximo(
        vozNarrador: String,
        motorNarrador: String,
        ritmo: Int,
        synthesizer: TtsSynthesizer
    ) {
        val ctx = ContextoAntecipacao(vozNarrador, motorNarrador, ritmo, synthesizer)
        val usaAntecipacaoContinua = vozNarrador.startsWith("supertonic-") ||
            vozNarrador.startsWith("pocket-") || vozNarrador.startsWith("phonon-") || vozNarrador.startsWith("moss-ptbr-")
        if (usaAntecipacaoContinua) {
            garantirAntecipacao(ctx)
        } else {
            val proximo = callbacks.indiceAtual() + 1
            if (proximo < callbacks.paragrafos().size) {
                preparoPorParagrafo.values.forEach { it.job.cancel() }
                preparoPorParagrafo.clear()
                alvoDoParagrafo(proximo, ctx)?.let { alvo ->
                    lancarPreparoDeParagrafo(alvo, synthesizer, SituacaoAFrente(0, 0f))
                }
            }
        }
    }

    /**
     * Prepara a janela de antecipação para começar a tocar [index] e aguarda o preparo desse índice
     * (nunca o dos seguintes), se estiver em voo para a voz esperada e o ritmo.
     */
    suspend fun prepararParaTocar(index: Int, vozNarrador: String, ritmo: Int) {
        antecipacaoJob?.cancel()
        descartarForaDaJanela(index, vozNarrador, ritmo)
        val vozEsperada = vozEsperadaDoParagrafo(index, vozNarrador)
        // Espera só a síntese DESTE parágrafo, se estiver em voo: nunca a dos seguintes.
        preparoPorParagrafo[index]?.takeIf { it.voz == vozEsperada && it.ritmo == ritmo }?.job?.join()
    }

    fun consumirPrimeiraOracao(index: Int, voz: String, ritmo: Int, texto: String): PrefetchedAudio? {
        val audio = primeiraOracaoPorParagrafo.remove(index)
        return audio?.takeIf {
            it.voice == voz && it.speedPct == ritmo && it.textHash == texto.hashCode()
        }
    }

    fun consumirSegundaOracao(index: Int, voz: String, ritmo: Int, texto: String?): PrefetchedAudio? {
        val audio = segundaOracaoPorParagrafo.remove(index)
        return audio?.takeIf {
            texto != null && it.voice == voz && it.speedPct == ritmo && it.textHash == texto.hashCode()
        }
    }

    /** Cancela imediatamente o laço e preparos em voo de outros índices (prioridade absoluta ao salto do usuário). */
    fun cancelarExceto(indicePreservar: Int) {
        antecipacaoJob?.cancel()
        antecipacaoJob = null
        preparoPorParagrafo
            .filterKeys { it != indicePreservar }
            .forEach { (chave, preparo) ->
                preparo.job.cancel()
                preparoPorParagrafo.remove(chave)
            }
    }

    /** Zera toda a antecipação: laço, sínteses em voo e aberturas guardadas. */
    fun limpar() {
        antecipacaoJob?.cancel()
        antecipacaoJob = null
        preparoPorParagrafo.values.forEach { it.job.cancel() }
        preparoPorParagrafo.clear()
        primeiraOracaoPorParagrafo.clear()
        segundaOracaoPorParagrafo.clear()
        rtfMedido = null
        vozUltimaMedicao = null
    }

    fun soltarForaDaJanela(indiceAtivo: Int) {
        val manterAte = indiceAtivo + 1
        fun foraDaJanelaCurta(chave: Int) = chave < indiceAtivo || chave > manterAte
        preparoPorParagrafo
            .filter { (chave, _) -> foraDaJanelaCurta(chave) }
            .forEach { (chave, preparo) ->
                preparo.job.cancel()
                preparoPorParagrafo.remove(chave)
            }
        val descartar: (Int, PrefetchedAudio) -> Boolean = { chave, _ -> foraDaJanelaCurta(chave) }
        removerAudios(primeiraOracaoPorParagrafo, descartar)
        removerAudios(segundaOracaoPorParagrafo, descartar)
    }

    fun limparParaTeste() {
        primeiraOracaoPorParagrafo.clear()
        segundaOracaoPorParagrafo.clear()
    }

    fun registrarPrimeiraOracaoParaTeste(indice: Int, audio: PrefetchedAudio) {
        primeiraOracaoPorParagrafo[indice] = audio
    }

    fun ativo(): Boolean = antecipacaoJob?.isActive == true || preparoPorParagrafo.values.any { it.job.isActive }

    /**
     * Laço de antecipação (Supertonic e Pocket): prepara os parágrafos que vêm depois do atual, um por vez,
     * enquanto [PlanoDeAntecipacao.devePreparar] disser que cabe mais. Roda em [antecipacaoJob]; cancelá-lo (o
     * play() faz isso) não derruba as sínteses em voo, que são Jobs independentes em [preparoPorParagrafo].
     */
    private fun garantirAntecipacao(ctx: ContextoAntecipacao) {
        if (vozUltimaMedicao != ctx.vozNarrador) {
            vozUltimaMedicao = ctx.vozNarrador
            rtfMedido = null
        }
        antecipacaoJob?.cancel()
        antecipacaoJob = coroutineScope.launch {
            val velocidade = (ctx.ritmo / RITMO_BASE * callbacks.multiplicadorVelocidade())
                .coerceAtLeast(VELOCIDADE_MINIMA_ANTECIPACAO)
            val janela = PlanoDeAntecipacao.janelaAdaptativa(rtfMedido, callbacks.modoEconomiaBateria())
            var situacao = SituacaoAFrente(0, segundosRestantesDoAtual(velocidade))
            var i = callbacks.indiceAtual() + 1
            while (i <= callbacks.paragrafos().lastIndex &&
                PlanoDeAntecipacao.devePreparar(
                    situacao.segundosProntos,
                    situacao.paragrafosProntos,
                    janela.orcamentoS,
                    janela.limiteParagrafos
                )
            ) {
                ensureActive()
                // Null = para aqui: a síntese falhou ou o parágrafo exige outro motor TTS (não acordamos outro
                // processo isolado só para antecipação).
                situacao = situacaoDepoisDe(i, ctx, situacao, velocidade) ?: break
                i++
            }
        }
    }

    /**
     * Prepara o parágrafo [indice] e devolve o que passa a estar pronto à frente; [situacao] intacta se ele não tem o
     * que falar (sem letra nem dígito). Null encerra a antecipação: síntese que falhou ou parágrafo cuja voz usa
     * outro motor TTS.
     */
    private suspend fun situacaoDepoisDe(
        indice: Int,
        ctx: ContextoAntecipacao,
        situacao: SituacaoAFrente,
        velocidade: Float
    ): SituacaoAFrente? = when {
        callbacks.paragrafos()[indice].texto.none { it.isLetterOrDigit() } -> situacao
        else -> alvoDoParagrafo(indice, ctx)?.let { alvo ->
            prepararSePreciso(alvo, ctx.synthesizer, situacao)?.let { pronta ->
                SituacaoAFrente(
                    paragrafosProntos = situacao.paragrafosProntos + 1,
                    segundosProntos = situacao.segundosProntos + duracaoDaAberturaS(alvo, pronta, velocidade)
                )
            }
        }
    }

    /**
     * Resolve qual voz e trecho antecipar para [indice]. Em falas de personagem no MESMO motor do narrador,
     * antecipa normalmente (parágrafo inteiro/1ª oração em fala única; 1º segmento em parágrafo misto).
     * Em motor diferente do narrador, devolve null para não abrir outro processo isolado em segundo plano.
     */
    private fun alvoDoParagrafo(indice: Int, ctx: ContextoAntecipacao): AlvoDePreparo? {
        val plano = callbacks.planoDoParagrafo(indice, ctx.vozNarrador)
        val primeiro = plano?.firstOrNull()
        return when {
            primeiro == null -> AlvoDePreparo(indice, ctx.vozNarrador, ctx.ritmo)
            VoiceCatalog.effectiveEngine(primeiro.voiceId, ctx.motorNarrador) != ctx.motorNarrador -> null
            else -> AlvoDePreparo(
                indice = indice,
                voz = primeiro.voiceId,
                ritmo = ctx.ritmo,
                textoSegmento = if (plano.size > 1) primeiro.text else null
            )
        }
    }

    private fun vozEsperadaDoParagrafo(indice: Int, vozNarrador: String): String =
        callbacks.planoDoParagrafo(indice, vozNarrador)?.firstOrNull()?.voiceId ?: vozNarrador

    /**
     * Devolve a abertura do parágrafo [alvo] (já pronta ou sintetizada agora). Só espera o preparo DESTE parágrafo;
     * a síntese fica em fila no motor, então não se lança outra enquanto houver orações do atual em voo.
     */
    private suspend fun prepararSePreciso(
        alvo: AlvoDePreparo,
        synthesizer: TtsSynthesizer,
        situacao: SituacaoAFrente
    ): PrefetchedAudio? {
        aberturaPronta(alvo)?.let { return it }
        val preparo = preparoPorParagrafo[alvo.indice]
            ?.takeIf { it.voz == alvo.voz && it.ritmo == alvo.ritmo }
            ?: run {
                // Preparo antigo deste índice, de outra voz ou ritmo: não pode haver dois em voo para ele.
                preparoPorParagrafo[alvo.indice]?.job?.cancel()
                callbacks.aguardarOracoesPendentes()
                lancarPreparoDeParagrafo(alvo, synthesizer, situacao)
            }
        preparo.job.join()
        return aberturaPronta(alvo)
    }

    /** Sintetiza, em um Job independente, a abertura do parágrafo [alvo] e a registra por índice. */
    private fun lancarPreparoDeParagrafo(
        alvo: AlvoDePreparo,
        synthesizer: TtsSynthesizer,
        situacao: SituacaoAFrente
    ): PreparoDeParagrafo {
        // LAZY: o Job entra no mapa antes de começar, para que nenhum join veja um preparo ainda não registrado.
        val job = coroutineScope.launch(start = CoroutineStart.LAZY) {
            val meuJob = currentCoroutineContext()[Job]
            val inicioNs = System.nanoTime()
            try {
                val path = sintetizarAbertura(alvo, synthesizer)
                atualizarRtfMedido(path, inicioNs)
                registrarLookahead(alvo, path, inicioNs, situacao)
            } finally {
                if (preparoPorParagrafo[alvo.indice]?.job === meuJob) preparoPorParagrafo.remove(alvo.indice)
            }
        }
        val preparo = PreparoDeParagrafo(alvo.voz, alvo.ritmo, job)
        preparoPorParagrafo[alvo.indice] = preparo
        job.start()
        return preparo
    }

    /**
     * Em parágrafo multi-voz, sintetiza o 1º segmento; em fala única/narrador, unidade única vai inteira para o
     * prefetch de parágrafos e multi-unidade vai para a 1ª (e 2ª) oração.
     */
    private suspend fun CoroutineScope.sintetizarAbertura(
        alvo: AlvoDePreparo,
        synthesizer: TtsSynthesizer
    ): String? {
        val segmento = alvo.textoSegmento
        if (segmento != null) {
            val path = withContext(Dispatchers.IO) { synthesizer.synthesize(segmento, alvo.voz, alvo.ritmo) }
            if (path != null) {
                primeiraOracaoPorParagrafo[alvo.indice] =
                    PrefetchedAudio(path, alvo.voz, alvo.ritmo, segmento.hashCode())
                Log.d(TAG, "1º segmento do parágrafo ${alvo.indice} pré-sintetizado: $path")
            }
            return path
        }
        val texto = callbacks.paragrafos()[alvo.indice].texto
        val unidades = callbacks.oracoesDoParagrafo(texto, alvo.voz)
        return when {
            unidades.isEmpty() -> null
            unidades.size == 1 -> sintetizarParagrafoInteiro(alvo, texto, synthesizer)
            else -> sintetizarPrimeirasOracoes(alvo, unidades, synthesizer)
        }
    }

    private suspend fun sintetizarParagrafoInteiro(
        alvo: AlvoDePreparo,
        texto: String,
        synthesizer: TtsSynthesizer
    ): String? {
        val path = withContext(Dispatchers.IO) { synthesizer.synthesize(texto, alvo.voz, alvo.ritmo) }
        if (path != null) {
            callbacks.registrarParagrafoPrefetch(
                alvo.indice,
                PrefetchedAudio(path, alvo.voz, alvo.ritmo, texto.hashCode())
            )
            Log.d(TAG, "Parágrafo ${alvo.indice} (unidade única) pré-sintetizado: $path")
        }
        return path
    }

    private suspend fun CoroutineScope.sintetizarPrimeirasOracoes(
        alvo: AlvoDePreparo,
        unidades: List<OracaoGuia>,
        synthesizer: TtsSynthesizer
    ): String? {
        val primeiro = unidades[0]
        // A 2ª só entra em paralelo com o kokoro, que sintetiza em duas vagas. Supertonic e Pocket sintetizam em
        // uma vaga só: a 2ª atrasava a 1ª, e o play do parágrafo esperava as duas (medido: 13 s de silêncio depois
        // de um parágrafo curto). Sem ela, a 2ª sai do prefetch normal assim que a 1ª começa a tocar.
        val segundo = unidades.getOrNull(1)
            ?.takeUnless {
                alvo.voz.startsWith("supertonic-") || alvo.voz.startsWith("pocket-") ||
                    alvo.voz.startsWith("phonon-") || alvo.voz.startsWith("moss-ptbr-")
            }
        val jobPrimeiro = async(Dispatchers.IO) {
            synthesizer.synthesize(primeiro.textoParaSintese, alvo.voz, alvo.ritmo)
        }
        val jobSegundo = segundo?.let {
            async(Dispatchers.IO) { synthesizer.synthesize(it.textoParaSintese, alvo.voz, alvo.ritmo) }
        }
        val pathPrimeiro = jobPrimeiro.await()
        if (pathPrimeiro != null) {
            primeiraOracaoPorParagrafo[alvo.indice] =
                PrefetchedAudio(pathPrimeiro, alvo.voz, alvo.ritmo, primeiro.textoParaSintese.hashCode())
            Log.d(TAG, "1ª oração do parágrafo ${alvo.indice} pré-sintetizada: $pathPrimeiro")
        }
        val pathSegundo = jobSegundo?.await()
        if (segundo != null && pathSegundo != null) {
            segundaOracaoPorParagrafo[alvo.indice] =
                PrefetchedAudio(pathSegundo, alvo.voz, alvo.ritmo, segundo.textoParaSintese.hashCode())
            Log.d(TAG, "2ª oração do parágrafo ${alvo.indice} pré-sintetizada: $pathSegundo")
        }
        return pathPrimeiro
    }

    private fun atualizarRtfMedido(path: String?, inicioNs: Long) {
        val duracaoMs = path?.let { duracaoDoWavMs(File(it)) } ?: return
        if (duracaoMs < DURACAO_MIN_MEDICAO_MS) return
        val sinteseMs = (System.nanoTime() - inicioNs) / NS_POR_MS_DIAGNOSTICO
        val amostra = (sinteseMs.toFloat() / duracaoMs.toFloat()).coerceIn(RTF_MIN_VALIDO, RTF_MAX_VALIDO)
        val anterior = rtfMedido
        rtfMedido = if (anterior == null) amostra else anterior * PESO_RTF_ANTERIOR + amostra * PESO_RTF_NOVO
    }

    /** Diagnóstico (só no APK de teste): um parágrafo antecipado ficou pronto, com quanto já estava à frente. */
    private fun registrarLookahead(alvo: AlvoDePreparo, path: String?, inicioNs: Long, situacao: SituacaoAFrente) {
        if (!DiagnosticoSintese.ativo(context)) return
        val duracaoMs = path?.let { duracaoDoWavMs(File(it)) }
        DiagnosticoSintese.registrar(
            context, "guiada.lookahead",
            "indice" to alvo.indice,
            "audio_s" to duracaoMs?.let { it / MS_POR_SEGUNDO_DIAGNOSTICO.toFloat() },
            "sintese_ms" to (System.nanoTime() - inicioNs) / NS_POR_MS_DIAGNOSTICO,
            "prontos_a_frente" to situacao.paragrafosProntos,
            "segundos_a_frente" to situacao.segundosProntos
        )
    }

    /**
     * Segundos de leitura do parágrafo [indice] já pronto, divididos pela velocidade. Multi-unidade: o WAV é só a
     * 1ª oração, então escala pela proporção de letras do parágrafo inteiro (ou estima tudo por letras, se o WAV
     * não puder ser lido). Assim o orçamento de áudio não fica subestimado.
     */
    private fun duracaoDaAberturaS(alvo: AlvoDePreparo, pronta: PrefetchedAudio, velocidade: Float): Float {
        val texto = callbacks.paragrafos()[alvo.indice].texto
        val ms = duracaoDoWavMs(File(pronta.path))
        val segundos = if (ms != null) {
            val letrasDaAbertura = when {
                alvo.textoSegmento != null -> alvo.textoSegmento.length.coerceAtLeast(1)
                else -> {
                    val unidades = callbacks.oracoesDoParagrafo(texto, pronta.voice)
                    if (unidades.size > 1) {
                        unidades.firstOrNull()?.texto?.length?.coerceAtLeast(1) ?: texto.length
                    } else {
                        texto.length
                    }
                }
            }.coerceAtLeast(1)
            val fracao = texto.length.toFloat() / letrasDaAbertura
            ms / MS_POR_SEGUNDO_DIAGNOSTICO.toFloat() * fracao
        } else {
            PlanoDeAntecipacao.estimarSegundosPorLetras(texto.length)
        }
        return segundos / velocidade
    }

    /** Quanto falta do parágrafo atual, em segundos de leitura (pelo tamanho do texto e pelo progresso). */
    private fun segundosRestantesDoAtual(velocidade: Float): Float {
        val restante = (1f - callbacks.progressoAtual()).coerceIn(0f, 1f)
        val letras = callbacks.paragrafos()[callbacks.indiceAtual()].texto.length
        return PlanoDeAntecipacao.estimarSegundosPorLetras(letras) * restante / velocidade
    }

    /** A abertura do parágrafo [alvo] já sintetizada para esta voz, ritmo e texto (e com o arquivo no disco). */
    private fun aberturaPronta(alvo: AlvoDePreparo): PrefetchedAudio? {
        val segmento = alvo.textoSegmento
        val pronta = if (segmento != null) {
            primeiraOracaoPorParagrafo[alvo.indice]?.takeIf { it.textHash == segmento.hashCode() }
        } else {
            val texto = callbacks.paragrafos()[alvo.indice].texto
            val unidades = callbacks.oracoesDoParagrafo(texto, alvo.voz)
            if (unidades.isEmpty()) return null
            if (unidades.size == 1) {
                callbacks.obterParagrafoPrefetch(alvo.indice)?.takeIf { it.textHash == texto.hashCode() }
            } else {
                primeiraOracaoPorParagrafo[alvo.indice]
                    ?.takeIf { it.textHash == unidades[0].textoParaSintese.hashCode() }
            }
        }
        return pronta?.takeIf { it.voice == alvo.voz && it.speedPct == alvo.ritmo && File(it.path).exists() }
    }

    /**
     * Tira o que ficou para trás, fora da janela ou de outra voz/ritmo, dos mapas de síntese e dos de áudio.
     * Só tira as referências: os arquivos continuam no TtsChunkCache (LRU), e um pedido de volta reaproveita.
     */
    private fun descartarForaDaJanela(indice: Int, vozNarrador: String, ritmo: Int) {
        val ultimo = indice + PlanoDeAntecipacao.LIMITE_PARAGRAFOS_A_FRENTE
        fun foraDaJanela(chave: Int) = chave < indice || chave > ultimo
        preparoPorParagrafo
            .filter { (chave, preparo) ->
                foraDaJanela(chave) || preparo.voz != vozEsperadaDoParagrafo(chave, vozNarrador) ||
                    preparo.ritmo != ritmo
            }
            .forEach { (chave, preparo) ->
                preparo.job.cancel()
                preparoPorParagrafo.remove(chave)
            }
        val descartarAudio: (Int, PrefetchedAudio) -> Boolean = { chave, audio ->
            foraDaJanela(chave) || audio.voice != vozEsperadaDoParagrafo(chave, vozNarrador) ||
                audio.speedPct != ritmo
        }
        callbacks.removerParagrafosPrefetchOnde(descartarAudio)
        removerAudios(primeiraOracaoPorParagrafo, descartarAudio)
        removerAudios(segundaOracaoPorParagrafo, descartarAudio)
    }

    private fun <V> removerAudios(mapa: MutableMap<Int, V>, descartar: (Int, V) -> Boolean) {
        mapa.filter { (chave, valor) -> descartar(chave, valor) }.keys.forEach { mapa.remove(it) }
    }
}
