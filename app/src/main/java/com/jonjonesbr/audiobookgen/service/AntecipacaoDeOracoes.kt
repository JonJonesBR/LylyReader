package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PlanoDeAntecipacao
import com.jonjonesbr.audiobookgen.domain.lerCabecalhoWav
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.narrar
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import com.jonjonesbr.audiobookgen.util.OracaoGuia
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

/** Duração do WAV em milissegundos pelo cabeçalho; null se o arquivo não for um WAV legível. */
internal fun duracaoDoWavMs(arquivo: File): Long? = runCatching {
    RandomAccessFile(arquivo, "r").use { raf ->
        lerCabecalhoWav(raf)?.takeIf { it.taxa > 0 && it.canais > 0 }?.let {
            it.tamanhoDados * MS_POR_SEGUNDO_DIAGNOSTICO /
                (it.taxa.toLong() * it.canais * (it.bitsPorAmostra / BITS_POR_BYTE_DIAGNOSTICO))
        }
    }
}.getOrNull()

/** Parágrafo a preparar com antecedência: índice, voz e ritmo em que o áudio é sintetizado. */
private data class AlvoDePreparo(val indice: Int, val voz: String, val ritmo: Int)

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
        val temFalasDeOutraVoz: (indice: Int, voz: String) -> Boolean,
        val aguardarOracoesPendentes: suspend () -> Unit,
        val obterParagrafoPrefetch: (indice: Int) -> PrefetchedAudio?,
        val registrarParagrafoPrefetch: (indice: Int, audio: PrefetchedAudio) -> Unit,
        val removerParagrafosPrefetchOnde: ((Int, PrefetchedAudio) -> Boolean) -> Unit
    )

    // Antecipação de parágrafos (Supertonic e Pocket): o laço `antecipacaoJob` anda à frente do parágrafo que
    // toca e prepara um parágrafo por vez (ver PlanoDeAntecipacao). Cada síntese é um Job por índice, em
    // `preparoPorParagrafo`, e o play() espera só o do índice que vai tocar. Só é lido/escrito na Main.
    private var antecipacaoJob: Job? = null
    private val preparoPorParagrafo = mutableMapOf<Int, PreparoDeParagrafo>()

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
        voz: String,
        ritmo: Int,
        synthesizer: TtsSynthesizer
    ) {
        if (voz.startsWith("supertonic-") || voz.startsWith("pocket-") || voz.startsWith("phonon-")) {
            garantirAntecipacao(voz, ritmo, synthesizer)
            return
        }
        val proximo = callbacks.indiceAtual() + 1
        if (proximo >= callbacks.paragrafos().size) return
        preparoPorParagrafo.values.forEach { it.job.cancel() }
        preparoPorParagrafo.clear()
        lancarPreparoDeParagrafo(AlvoDePreparo(proximo, voz, ritmo), synthesizer, SituacaoAFrente(0, 0f))
    }

    /**
     * Prepara a janela de antecipação para começar a tocar [index] e aguarda o preparo desse índice
     * (nunca o dos seguintes), se estiver em voo para a mesma voz e ritmo.
     */
    suspend fun prepararParaTocar(index: Int, voz: String, ritmo: Int) {
        antecipacaoJob?.cancel()
        descartarForaDaJanela(index, voz, ritmo)
        // Espera só a síntese DESTE parágrafo, se estiver em voo: nunca a dos seguintes.
        preparoPorParagrafo[index]?.takeIf { it.voz == voz && it.ritmo == ritmo }?.job?.join()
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

    /** Zera toda a antecipação: laço, sínteses em voo e aberturas guardadas. */
    fun limpar() {
        antecipacaoJob?.cancel()
        antecipacaoJob = null
        preparoPorParagrafo.values.forEach { it.job.cancel() }
        preparoPorParagrafo.clear()
        primeiraOracaoPorParagrafo.clear()
        segundaOracaoPorParagrafo.clear()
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
    private fun garantirAntecipacao(
        voz: String,
        ritmo: Int,
        synthesizer: TtsSynthesizer
    ) {
        antecipacaoJob?.cancel()
        antecipacaoJob = coroutineScope.launch {
            val velocidade = (ritmo / RITMO_BASE * callbacks.multiplicadorVelocidade())
                .coerceAtLeast(VELOCIDADE_MINIMA_ANTECIPACAO)
            var situacao = SituacaoAFrente(0, segundosRestantesDoAtual(velocidade))
            var i = callbacks.indiceAtual() + 1
            while (i <= callbacks.paragrafos().lastIndex &&
                PlanoDeAntecipacao.devePreparar(situacao.segundosProntos, situacao.paragrafosProntos)
            ) {
                ensureActive()
                // Null = para aqui: a síntese falhou (não repete em rajada; o próximo gatilho tenta de novo) ou o
                // parágrafo tem falas de outra voz.
                situacao = situacaoDepoisDe(AlvoDePreparo(i, voz, ritmo), synthesizer, situacao, velocidade) ?: break
                i++
            }
        }
    }

    /**
     * Prepara o parágrafo [alvo] e devolve o que passa a estar pronto à frente; [situacao] intacta se ele não tem o
     * que falar (sem letra nem dígito). Null encerra a antecipação: síntese que falhou ou parágrafo de falas de
     * outra voz, que sai por [ReproducaoPorFalantes.tocar] e disputaria o motor com a antecipação.
     */
    private suspend fun situacaoDepoisDe(
        alvo: AlvoDePreparo,
        synthesizer: TtsSynthesizer,
        situacao: SituacaoAFrente,
        velocidade: Float
    ): SituacaoAFrente? {
        return when {
            callbacks.temFalasDeOutraVoz(alvo.indice, alvo.voz) -> null
            callbacks.paragrafos()[alvo.indice].texto.none { it.isLetterOrDigit() } -> situacao
            else -> prepararSePreciso(alvo.indice, alvo.voz, alvo.ritmo, synthesizer, situacao)?.let { pronta ->
                SituacaoAFrente(
                    paragrafosProntos = situacao.paragrafosProntos + 1,
                    segundosProntos = situacao.segundosProntos + duracaoDaAberturaS(alvo.indice, pronta, velocidade)
                )
            }
        }
    }

    /**
     * Devolve a abertura do parágrafo [i] (já pronta ou sintetizada agora). Só espera o preparo DESTE parágrafo; a
     * síntese fica em fila no motor, então não se lança outra enquanto houver orações do atual em voo.
     */
    private suspend fun prepararSePreciso(
        i: Int,
        voz: String,
        ritmo: Int,
        synthesizer: TtsSynthesizer,
        situacao: SituacaoAFrente
    ): PrefetchedAudio? {
        aberturaPronta(i, voz, ritmo)?.let { return it }
        val preparo = preparoPorParagrafo[i]?.takeIf { it.voz == voz && it.ritmo == ritmo } ?: run {
            // Preparo antigo deste índice, de outra voz ou ritmo: não pode haver dois em voo para ele.
            preparoPorParagrafo[i]?.job?.cancel()
            callbacks.aguardarOracoesPendentes()
            lancarPreparoDeParagrafo(AlvoDePreparo(i, voz, ritmo), synthesizer, situacao)
        }
        preparo.job.join()
        return aberturaPronta(i, voz, ritmo)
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

    /** Parágrafo de unidade única vai inteiro para o prefetch de parágrafos; multi-unidade, a 1ª (e a 2ª) oração. */
    private suspend fun CoroutineScope.sintetizarAbertura(
        alvo: AlvoDePreparo,
        synthesizer: TtsSynthesizer
    ): String? {
        val texto = callbacks.paragrafos()[alvo.indice].texto
        val unidades = callbacks.oracoesDoParagrafo(texto, alvo.voz)
        return when {
            unidades.isEmpty() -> null
            unidades.size == 1 -> sintetizarParagrafoInteiro(alvo, unidades.single().paraParagrafo(texto), synthesizer)
            else -> sintetizarPrimeirasOracoes(alvo, unidades, synthesizer)
        }
    }

    private fun OracaoGuia.paraParagrafo(texto: String) = if (perfilV3 == null) OracaoGuia(texto, 0) else this

    private suspend fun sintetizarParagrafoInteiro(
        alvo: AlvoDePreparo,
        oracao: OracaoGuia,
        synthesizer: TtsSynthesizer
    ): String? {
        val path = withContext(Dispatchers.IO) { synthesizer.narrar(oracao, alvo.voz, alvo.ritmo) }
        if (path != null) {
            callbacks.registrarParagrafoPrefetch(
                alvo.indice,
                PrefetchedAudio(path, alvo.voz, alvo.ritmo, oracao.chaveDeAudio.hashCode())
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
                    alvo.voz.startsWith("phonon-")
            }
        val jobPrimeiro = async(Dispatchers.IO) {
            synthesizer.narrar(primeiro, alvo.voz, alvo.ritmo)
        }
        val jobSegundo = segundo?.let {
            async(Dispatchers.IO) { synthesizer.narrar(it, alvo.voz, alvo.ritmo) }
        }
        val pathPrimeiro = jobPrimeiro.await()
        if (pathPrimeiro != null) {
            primeiraOracaoPorParagrafo[alvo.indice] =
                PrefetchedAudio(pathPrimeiro, alvo.voz, alvo.ritmo, primeiro.chaveDeAudio.hashCode())
            Log.d(TAG, "1ª oração do parágrafo ${alvo.indice} pré-sintetizada: $pathPrimeiro")
        }
        val pathSegundo = jobSegundo?.await()
        if (segundo != null && pathSegundo != null) {
            segundaOracaoPorParagrafo[alvo.indice] =
                PrefetchedAudio(pathSegundo, alvo.voz, alvo.ritmo, segundo.chaveDeAudio.hashCode())
            Log.d(TAG, "2ª oração do parágrafo ${alvo.indice} pré-sintetizada: $pathSegundo")
        }
        return pathPrimeiro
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
    private fun duracaoDaAberturaS(indice: Int, pronta: PrefetchedAudio, velocidade: Float): Float {
        val texto = callbacks.paragrafos()[indice].texto
        val unidades = callbacks.oracoesDoParagrafo(texto, pronta.voice)
        val ms = duracaoDoWavMs(File(pronta.path))
        val segundos = if (ms != null) {
            val letrasDaPrimeira = unidades.firstOrNull()?.texto?.length?.coerceAtLeast(1) ?: texto.length
            val fracao = if (unidades.size > 1) texto.length.toFloat() / letrasDaPrimeira else 1f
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

    /** A abertura do parágrafo [indice] já sintetizada para esta voz, ritmo e texto (e com o arquivo no disco). */
    private fun aberturaPronta(indice: Int, voz: String, ritmo: Int): PrefetchedAudio? {
        val texto = callbacks.paragrafos()[indice].texto
        val unidades = callbacks.oracoesDoParagrafo(texto, voz)
        if (unidades.isEmpty()) return null
        val pronta = if (unidades.size == 1) {
            val chave = unidades.single().paraParagrafo(texto).chaveDeAudio
            callbacks.obterParagrafoPrefetch(indice)?.takeIf { it.textHash == chave.hashCode() }
        } else {
            primeiraOracaoPorParagrafo[indice]?.takeIf { it.textHash == unidades[0].chaveDeAudio.hashCode() }
        }
        return pronta?.takeIf { it.voice == voz && it.speedPct == ritmo && File(it.path).exists() }
    }

    /**
     * Tira o que ficou para trás, fora da janela ou de outra voz/ritmo, dos mapas de síntese e dos de áudio.
     * Só tira as referências: os arquivos continuam no TtsChunkCache (LRU), e um pedido de volta reaproveita.
     */
    private fun descartarForaDaJanela(indice: Int, voz: String, ritmo: Int) {
        val ultimo = indice + PlanoDeAntecipacao.LIMITE_PARAGRAFOS_A_FRENTE
        fun foraDaJanela(chave: Int) = chave < indice || chave > ultimo
        preparoPorParagrafo
            .filter { (chave, preparo) -> foraDaJanela(chave) || preparo.voz != voz || preparo.ritmo != ritmo }
            .forEach { (chave, preparo) ->
                preparo.job.cancel()
                preparoPorParagrafo.remove(chave)
            }
        val descartarAudio: (Int, PrefetchedAudio) -> Boolean = { chave, audio ->
            foraDaJanela(chave) || audio.voice != voz || audio.speedPct != ritmo
        }
        callbacks.removerParagrafosPrefetchOnde(descartarAudio)
        removerAudios(primeiraOracaoPorParagrafo, descartarAudio)
        removerAudios(segundaOracaoPorParagrafo, descartarAudio)
    }

    private fun <V> removerAudios(mapa: MutableMap<Int, V>, descartar: (Int, V) -> Boolean) {
        mapa.filter { (chave, valor) -> descartar(chave, valor) }.keys.forEach { mapa.remove(it) }
    }
}
