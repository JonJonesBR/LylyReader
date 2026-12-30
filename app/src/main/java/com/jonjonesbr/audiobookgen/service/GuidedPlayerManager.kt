package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.ReadingStartDetector
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import com.jonjonesbr.audiobookgen.domain.inferirTipoParagrafo
import com.jonjonesbr.audiobookgen.util.InicioRapidoEdge
import com.jonjonesbr.audiobookgen.util.MapeadorPalavraEdge
import com.jonjonesbr.audiobookgen.util.PalavraSincronizada
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.MigracaoDaPosicao
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.ContadorDeEscuta
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VisibilidadeDoApp
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.jonjonesbr.audiobookgen.player.AudioPlayerEngine
import com.jonjonesbr.audiobookgen.player.FabricaDePlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

data class GuidedState(
    val index: Int,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val progressPct: Float = 0f,
    val error: String? = null,
    // True só quando index == -1 pelo LIVRO TER ACABADO: fim do último livro da fila, ou de um livro avulso
    // (último parágrafo concluído em next()). Distingue do usuário fechar a guiada manualmente (botão fechar,
    // sair da tela), que também zera pra -1 mas com livroConcluido = false.
    val livroConcluido: Boolean = false,
    /** Intervalo da palavra falada no parágrafo atual (Edge WordBoundary), ou null nos demais motores. */
    val palavraAtual: IntRange? = null
)

class GuidedPlayerManager(
    private val context: Context,
    private val pythonUseCase: PythonEngineUseCase,
    // Escopo das coroutines do player. O padrão é o de produção (Main + SupervisorJob); testes podem
    // passar um escopo com TestDispatcher para controlar o tempo sem mudar o comportamento do app.
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
) {
    companion object {
        private const val NS_POR_MS_DIAGNOSTICO = 1_000_000L
        /** `ritmo` é percentual (100 = normal) — converte para multiplicador de velocidade. */
        private const val RITMO_BASE = 100f
        // Texto mínimo e descartável só para forçar o carregamento da sessão ORT do kokoro
        // (ver preAquecerKokoroSeConfigurado) — nunca chega ao usuário.
        private const val TEXTO_PRE_AQUECIMENTO_KOKORO = "Preparando a leitura guiada."

        // Incrementa a cada instância — identifica de forma única cada sessão de leitura
        // guiada (um novo livro ou uma reinicialização do manager gera um token novo), para
        // observadores assíncronos (SleepTimerManager, GuidedReadingService) distinguirem
        // eventos de uma sessão já substituída dos da sessão vigente.
        private val tokenGenerator = java.util.concurrent.atomic.AtomicLong(0)
    }

    /** Identifica esta instância/sessão de forma única — ver uso em [GuidedPlaybackBridge]. */
    val sessionToken: Long = tokenGenerator.incrementAndGet()

    private val TAG = "GuidedPlayerManager"

    private val appPrefs = AppPrefs(context)
    private val transicoesDaNarracao = if (DiagnosticoSintese.ativo(context)) TransicoesDaNarracao() else null

    private val perfil: PerfilDaLeituraGuiada = PerfilDaLeituraGuiada(
        context,
        appPrefs,
        PerfilDaLeituraGuiada.Callbacks(
            cancelarPreparo = { cancelarPreparo() },
            aplicarVelocidadeAoVivo = { mult ->
                transicoesDaNarracao?.invalidar()
                try { playerEngine?.setPlaybackSpeed(currentBaseSpeed * mult) } catch (e: Exception) {
                    Log.w(TAG, "Falha ao aplicar velocidade guiada", e)
                }
                velocidadeDoTrechoMudou()
            },
            aplicarTimbreNoPlayer = { timbre -> playerEngine?.setTimbre(timbre) }
        )
    )
    
    private var playerEngine: AudioPlayerEngine? = null
    private var paragraphs: List<Paragrafo> = emptyList()
    internal val paragrafosDaNarracao: List<Paragrafo> get() = paragraphs
    @Volatile private var palavrasDoTrecho: List<PalavraSincronizada> = emptyList()
    
    private var currentIndex = -1
    // Texto do parágrafo que play() começou a ler, na lista daquele momento. Ao reabrir o leitor o texto chega duas
    // vezes (bruto, depois limpo) e cada troca remapeia o índice: sem esta âncora o segundo remapeamento partia do
    // primeiro, que podia ter caído no parágrafo vizinho, e o marcador ficava um à frente do áudio.
    private var textoAncora: String? = null
    private val speedMultiplier: Float get() = perfil.speedMultiplier
    private var currentBaseSpeed: Float = 1.0f
    private val contadorDeEscuta = ContadorDeEscuta { appPrefs.registroDeEstatisticas }

    val playbackSpeedMultiplier: Float get() = speedMultiplier

    /** Ajusta a velocidade de reprodução ao vivo (aplica já no parágrafo atual). */
    fun setSpeedMultiplier(mult: Float) {
        perfil.definirVelocidade(mult, caminhoArquivo)
    }

    /** A velocidade mudou ao vivo: a barra da sessão só anda na velocidade nova a partir de agora (rb-41). */
    private fun velocidadeDoTrechoMudou() {
        // Mesma conta do setPlaybackSpeed acima (sem o fator de fala, como o motor já faz).
        velocidadeDoTrecho = currentBaseSpeed * speedMultiplier
        if (playerEngine?.isPlaying() == true) publicarTrecho(tocando = true)
    }

    /** Registra a voz escolhida pelo usuário para o livro em leitura (perfil por documento). */
    fun registrarVozEscolhida(vozId: String, motor: String) {
        transicoesDaNarracao?.invalidar()
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
        perfil.registrarVozEscolhida(vozId, motor, caminhoArquivo)
    }

    /**
     * Relê o perfil do livro depois que "Voz e velocidade deste livro" (menu ⋮) o gravou direto no store:
     * aplica já a velocidade e, com voz nova, a próxima unidade sai nela.
     */
    fun recarregarPerfilDoLivro() {
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
        perfil.recarregarPerfilDoLivro(caminhoArquivo)
        conferirConfigDaTransicao()
    }

    /** Voz/motor efetivos para a síntese: perfil do livro, com fallback nas prefs globais. */
    private fun vozEMotorAtuais(): Pair<String, String> = perfil.vozEMotorAtuais()

    /** Voz/motor do narrador para este livro (perfil "Voz e velocidade deste livro" ou global). */
    fun vozEMotorDoLivro(): Pair<String, String> = perfil.vozEMotorAtuais()

    /** Profundidade de prefetch efetiva: sempre o padrão interno de [padraoDoMotor]. O controle manual
     *  (Ajustes › Buffering) saiu da tela; o campo bufferAdiante de perfis antigos é ignorado. */
    private fun profundidadePrefetchEfetiva(padraoDoMotor: Int): Int = padraoDoMotor

    // Nome exibido na notificação da leitura guiada (definido pela Activity)
    var trackName: String = context.getString(R.string.btn_leitura_guiada)
    // Caminho do documento em leitura (definido pela Activity), propagado ao bridge junto
    // com o token/trackName na mesma escrita — ver GuidedPlaybackBridge.activate(). Carrega o
    // perfil de voz/velocidade salvo para este livro, se houver (T4.3).
    var caminhoArquivo: String = ""
        set(value) {
            if (field != value) transicoesDaNarracao?.reiniciar()
            field = value
            perfil.carregarPara(value)
            if (value.isNotBlank()) {
                reproducaoPorFalantes.vozesAtivas = appPrefs.vozesPersonagensAtivas(value)
            }
        }

    /** Ajustes de áudio em vigor para este livro: o perfil dele, ou os globais de Configurações › Áudio. */
    fun ajustesDeAudio(): PerfilAudioLivro = perfil.ajustesDeAudio()

    fun temPerfilDeAudio(): Boolean = perfil.temPerfilDeAudio()

    /** `null` apaga o perfil do livro (volta aos ajustes globais). Aplica o timbre na hora. */
    fun definirPerfilDeAudio(perfil: PerfilAudioLivro?) {
        this.perfil.definirPerfilDeAudio(perfil, caminhoArquivo)
    }

    private val _state = MutableStateFlow(GuidedState(-1, isPlaying = false, isLoading = false))
    val state: StateFlow<GuidedState> = _state.asStateFlow()

    // Trecho do player para a barra da notificação (rb-41). Não vai no GuidedState: esse emite a cada tique e a
    // sessão só precisa saber quando o trecho começa, para, troca de velocidade ou termina.
    private val _trechoNaSessao = MutableStateFlow<TrechoNaSessao?>(null)
    internal val trechoNaSessao: StateFlow<TrechoNaSessao?> = _trechoNaSessao.asStateFlow()
    private var eventosDoTrecho = 0L
    // Velocidade efetiva passada ao play() do trecho atual (a que a barra anima).
    private var velocidadeDoTrecho = 1f

    /** Publica a leitura atual do player na sessão de mídia. Só nos eventos, nunca no tique de 50 ms. */
    private fun publicarTrecho(tocando: Boolean = playerEngine?.isPlaying() == true, terminou: Boolean = false) {
        val engine = playerEngine ?: return
        // Trecho com erro: o motor já está em Error e cada leitura posta MEDIA_ERROR de novo, que chamaria o
        // listener de erro outra vez (laço na main thread). Congela o trecho anterior com velocidade 0, sem ler.
        val leitura = if (trechoFalhou) {
            LeituraDoPlayer(duracaoMs = 0, posicaoMs = 0, tocando = false, velocidade = 0f)
        } else {
            LeituraDoPlayer(engine.getDuration(), engine.getCurrentPosition(), tocando, velocidadeDoTrecho, terminou)
        }
        _trechoNaSessao.value = trechoLido(
            leitura,
            _trechoNaSessao.value,
            ++eventosDoTrecho,
            SystemClock.elapsedRealtime()
        )
    }

    /** Toca um trecho e publica o início dele na sessão. Falha do player já foi publicada pelo listener de erro. */
    private fun tocarTrecho(audioFile: File, velocidade: Float, texto: String? = null) {
        velocidadeDoTrecho = velocidade
        // APK de teste: copia o áudio que vai tocar para Download/LylyDiag, para ouvi-lo fora do app e analisá-lo.
        com.jonjonesbr.audiobookgen.util.DiagnosticoSintese.exportarAudio(
            context, audioFile, "p$currentIndex", texto
        )
        val player = playerEngine
        fimDoTrechoNs = null
        inicioDoTrechoNs = null
        player?.play(audioFile, velocidade)
        if (!trechoFalhou) {
            // Ambos os players iniciam no play() síncrono, inclusive no caminho de reserva.
            if (transicoesDaNarracao != null && player != null) inicioDoTrechoNs = System.nanoTime()
            publicarTrecho(tocando = true)
        }
    }

    // ── Fila "Ler tudo" ─────────────────────────────────────────────────────────
    private val fila: FilaDaLeituraGuiada = FilaDaLeituraGuiada(
        context,
        coroutineScope,
        appPrefs,
        pythonUseCase,
        FilaDaLeituraGuiada.Callbacks(
            caminhoAtual = { caminhoArquivo },
            interromperParaTroca = {
                interromperAudio()
                cancelarPreparo()
                _state.update { GuidedState(currentIndex, isPlaying = false, isLoading = true) }
            },
            aguardarRetomada = { aguardarRetomada() },
            aplicarLivro = { trocarDeLivro(it) },
            encerrarComoConcluido = { stop(livroConcluido = true) }
        )
    )

    private val inicioRapidoEdge: ReproducaoInicioRapidoEdge = ReproducaoInicioRapidoEdge(
        context,
        appPrefs,
        ReproducaoInicioRapidoEdge.Callbacks(
            geracaoAtual = { geracaoDeReproducao },
            entrarModoOracoes = { chars ->
                modoOracoes = true
                paragrafoChars = chars
            },
            sairModoOracoes = { minhaGeracao ->
                if (minhaGeracao == geracaoDeReproducao) {
                    modoOracoes = false
                    oracaoCompletada = null
                    palavrasDoTrecho = emptyList()
                }
            },
            partesParaTomDasFalas = { perfil.partesParaTomDasFalas(it) },
            aoIniciarPrimeiraParte = { speedVal ->
                currentBaseSpeed = speedVal
                _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                startProgressPolling()
                registrarInicioDeParagrafo("inicio_rapido", "direta")
            },
            pausaEntrePartes = { textoParte, textoParagrafo, speedVal ->
                pausaDepoisDe(textoParte, textoParagrafo, false, speedVal)
            },
            pararProgressoEmErro = {
                stopProgressPolling()
                publicarTrecho(tocando = false)
            },
            prefetchProximo = { prefetchParagrafos.agendar(currentIndex + 1) },
            textoFinalDoParagrafo = { padrao -> paragraphs.getOrNull(currentIndex)?.texto ?: padrao },
            velocidadeEfetiva = { currentBaseSpeed * speedMultiplier },
            aguardarRetomada = { aguardarRetomada() },
            aoPlanejarPausaFinal = { registrarFimAntesDaPausa(it) },
            aoConcluirParagrafo = { minhaGeracao ->
                if (geracaoDeReproducao == minhaGeracao) onPlaybackCompleted()
            },
            reproduzirParte = { trecho, aoIniciar ->
                palavrasDoTrecho = trecho.palavras
                oracaoCharsInicio = trecho.parte.charsAcumulados
                oracaoChars = trecho.parte.texto.length
                aguardarRetomada()
                oracaoCompletada = CompletableDeferred()
                val fatorFala = if (trecho.perfilVozPersonagem != null) {
                    perfil.aplicarTimbreDoPersonagem(trecho.perfilVozPersonagem)
                } else {
                    perfil.aplicarTimbreDoTrecho(
                        trecho.partesDasFalas,
                        trecho.parte.charsAcumulados,
                        trecho.parte.texto.length,
                        paragrafoChars
                    )
                }
                trechoFalhou = false
                tocarTrecho(
                    trecho.arquivo,
                    trecho.speedVal * speedMultiplier * fatorFala,
                    trecho.parte.texto
                )
                if (!trechoFalhou) {
                    aoIniciar()
                    oracaoCompletada?.await()
                }
                !trechoFalhou
            },
            publicarErro = { indice, mensagem ->
                transicoesDaNarracao?.invalidar()
                _state.update {
                    GuidedState(indice, isPlaying = false, isLoading = false, error = mensagem)
                }
            }
        )
    )

    private val reproducaoPorFalantes: ReproducaoPorFalantes = ReproducaoPorFalantes(
        context,
        coroutineScope,
        ReproducaoPorFalantes.Callbacks(
            geracaoAtual = { geracaoDeReproducao },
            entrarModoOracoes = { chars ->
                modoOracoes = true
                paragrafoChars = chars
            },
            sairModoOracoes = { minhaGeracao ->
                if (minhaGeracao == geracaoDeReproducao) {
                    modoOracoes = false
                    oracaoCompletada = null
                }
            },
            criarSintetizador = { motor ->
                TtsSynthesizer.para(motor, context, pythonUseCase, caminhoArquivo) { getOnnxEngine() }
            },
            reproduzirSegmento = { segmento, aoIniciar ->
                oracaoCharsInicio = segmento.inicio
                oracaoChars = segmento.tamanho
                aguardarRetomada()
                oracaoCompletada = CompletableDeferred()
                val fatorPersonagem = perfil.aplicarTimbreDoPersonagem(segmento.perfilVoz)
                trechoFalhou = false
                tocarTrecho(segmento.arquivo, segmento.speedVal * speedMultiplier * fatorPersonagem)
                if (!trechoFalhou) {
                    aoIniciar()
                    oracaoCompletada?.await()
                }
                !trechoFalhou
            },
            aoIniciarPrimeiroSegmento = { speedVal ->
                registrarTransicaoDeParagrafo("direta")
                currentBaseSpeed = speedVal
                _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                startProgressPolling()
            },
            pausaDepoisDoSegmento = { textoSegmento, textoParagrafo, ultimo, speedVal ->
                pausaDepoisDe(textoSegmento, textoParagrafo, ultimo, speedVal)
            },
            aoPlanejarPausaFinal = { registrarFimAntesDaPausa(it) },
            publicarErro = { mensagem ->
                transicoesDaNarracao?.invalidar()
                _state.update {
                    GuidedState(currentIndex, isPlaying = false, isLoading = false, error = mensagem)
                }
            },
            aoConcluirParagrafo = { onPlaybackCompleted() },
            consumirPrimeiroSegmento = { indice, vozSeg, ritmo, texto ->
                antecipacao.consumirPrimeiraOracao(indice, vozSeg, ritmo, texto)
            },
            aoIniciarUltimoSegmento = { ritmo -> agendarProximoComNarrador(ritmo) }
        )
    )

    private val reproducaoPorOracoes: ReproducaoPorOracoes = ReproducaoPorOracoes(
        context,
        coroutineScope,
        ReproducaoPorOracoes.Callbacks(
            comandos = { comandosDeReproducao },
            geracaoAtual = { geracaoDeReproducao },
            indiceAtual = { currentIndex },
            multiplicadorVelocidade = { speedMultiplier },
            profundidadePrefetch = { padraoDoMotor -> profundidadePrefetchEfetiva(padraoDoMotor) },
            entrarModoOracoes = { chars ->
                modoOracoes = true
                paragrafoChars = chars
            },
            sairModoOracoes = { minhaGeracao ->
                if (minhaGeracao == geracaoDeReproducao) {
                    modoOracoes = false
                    oracaoCompletada = null
                    palavrasDoTrecho = emptyList()
                }
            },
            partesParaTomDasFalas = { perfil.partesParaTomDasFalas(it) },
            agendarProximoParagrafo = { _, ritmo, _ ->
                agendarProximoComNarrador(ritmo)
            },
            reproduzirUnidade = { unidade, aoIniciar ->
                val (_, motorAtual) = vozEMotorAtuais()
                palavrasDoTrecho = carregarPalavrasEdge(
                    motorAtual, unidade.arquivo, unidade.oracao.texto, unidade.oracao.charsAcumulados
                )
                oracaoCharsInicio = unidade.oracao.charsAcumulados
                oracaoChars = unidade.oracao.texto.length
                aguardarRetomada()
                oracaoCompletada = CompletableDeferred()
                val fatorFala = if (unidade.perfilVozPersonagem != null) {
                    perfil.aplicarTimbreDoPersonagem(unidade.perfilVozPersonagem)
                } else {
                    perfil.aplicarTimbreDoTrecho(
                        unidade.partesDasFalas,
                        unidade.oracao.charsAcumulados,
                        unidade.oracao.texto.length,
                        unidade.totalDasOracoes
                    )
                }
                trechoFalhou = false
                val comandosAntes = comandosDeReproducao
                // Só o multiplicador muda ao vivo (ação do usuário); speedVal é fixo dentro do parágrafo.
                // Não usar currentBaseSpeed aqui: ele é trocado logo abaixo, no 1º trecho do parágrafo.
                val multiplicadorAntes = speedMultiplier
                val inicioTocarNs = System.nanoTime()
                // A velocidade com que o trecho começou: uma mudança ao vivo durante o trecho não vale para ele.
                val velocidadeAplicada = unidade.speedVal * speedMultiplier * fatorFala
                tocarTrecho(unidade.arquivo, velocidadeAplicada, unidade.oracao.texto)
                if (!trechoFalhou) {
                    aoIniciar()
                    oracaoCompletada?.await()
                }
                if (trechoFalhou) {
                    null
                } else {
                    val tocouMs = (System.nanoTime() - inicioTocarNs) / NS_POR_MS_DIAGNOSTICO
                    // Se o usuário pausou, mexeu na velocidade ou trocou o trecho no meio, a medida não vale.
                    val medicaoValida = comandosDeReproducao == comandosAntes &&
                        speedMultiplier == multiplicadorAntes
                    ResultadoDaUnidade(velocidadeAplicada, tocouMs, medicaoValida)
                }
            },
            aoIniciarPrimeiraOracao = { speedVal, origemDoAudio ->
                currentBaseSpeed = speedVal
                _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                startProgressPolling()
                registrarInicioDeParagrafo("oracoes", origemDoAudio)
            },
            pausaDepoisDe = { textoTrecho, textoParagrafo, ultimo, speedVal ->
                pausaDepoisDe(textoTrecho, textoParagrafo, ultimo, speedVal)
            },
            aoPlanejarPausaFinal = { registrarFimAntesDaPausa(it) },
            motorPlayerEmUso = { playerEngine?.motorEmUso },
            aguardarRetomada = { aguardarRetomada() },
            publicarErro = { mensagem ->
                transicoesDaNarracao?.invalidar()
                _state.update {
                    GuidedState(currentIndex, isPlaying = false, isLoading = false, error = mensagem)
                }
            },
            aoConcluirParagrafo = { onPlaybackCompleted() }
        )
    )

    /** Próximos livros da fila, sem o atual. Vazia = leitura avulsa. */
    var filaSequencia: List<String>
        get() = fila.filaSequencia
        set(valor) { fila.filaSequencia = valor }

    val livrosDeixadosNaFila: Set<String> get() = fila.livrosDeixadosNaFila

    /** Preparando o próximo livro da fila (a sessão segue viva, só carregando). */
    val trocandoDeLivro: Boolean get() = fila.trocandoDeLivro

    /** Injetável nos testes. */
    internal var prepararLivroDaFila: suspend (String) -> LivroDaFila?
        get() = fila.prepararLivroDaFila
        set(valor) { fila.prepararLivroDaFila = valor }

    private var progressJob: Job? = null

    private var playJob: Job? = null

    // Cache para o engine ONNX — evita recriar sessões a cada parágrafo
    private var onnxEngine: com.jonjonesbr.audiobookgen.tts.OnnxTtsEngine? = null

    private fun getOnnxEngine(): com.jonjonesbr.audiobookgen.tts.OnnxTtsEngine {
        if (onnxEngine == null) {
            onnxEngine = com.jonjonesbr.audiobookgen.tts.OnnxTtsEngine(context)
        }
        return onnxEngine!!
    }

    private fun usaPipelineDeOracoes(engine: String): Boolean =
        engine == "kokoro" || engine == "onnx" || engine == "pocket" ||
            engine == "phonon" || engine == "moss" || engine == "neutts"

    private val prefetchParagrafos: PrefetchDeParagrafos = PrefetchDeParagrafos(
        coroutineScope,
        PrefetchDeParagrafos.Callbacks(
            paragrafos = { paragraphs },
            vozEMotorAtuais = { vozEMotorAtuais() },
            ritmoAtual = { appPrefs.ritmo },
            usaPipelineDeOracoes = { motor -> usaPipelineDeOracoes(motor) },
            criarSintetizador = { motor ->
                TtsSynthesizer.para(motor, context, pythonUseCase, caminhoArquivo) { getOnnxEngine() }
            },
            planoDoParagrafo = { indice, vozNarrador ->
                reproducaoPorFalantes.planoDoParagrafo(indice, vozNarrador)
            },
            modoEconomiaBateria = { emEconomiaDeBateria() }
        )
    )

    // ── Modo oração (motores locais: kokoro, onnx/Supertonic e Pocket) ──────────
    // O parágrafo toca como sequência de orações (DivisorDeOracoes): cada oração é
    // sintetizada com a PRÓXIMA já em andamento, então a primeira voz chega depois de
    // ~1 oração de síntese e o silêncio entre orações fica ~0 — em vez de esperar o
    // parágrafo inteiro (dezenas de segundos quando o RTF do motor é > 1, como no
    // kokoro). No onnx/Supertonic e Pocket (RTF abaixo de 1 nos aparelhos testados), o mesmo modo
    // serve pra narração contínua por frase, com as pausas naturais (ver pausaDepoisDe), em vez de
    // blocos de parágrafo inteiro — pedido explícito do usuário.
    // O estado/UI (índice, destaque, "N de M") continuam por PARÁGRAFO; o callback de
    // fim de áudio é roteado para o loop de orações enquanto uma sequência está ativa.
    @Volatile private var modoOracoes = false
    private val pausaDaLeitura = PausaDaLeitura()
    // O player avisou erro no trecho atual (arquivo inválido, falha do decodificador): o laço não espera um fim
    // que não vem, a tela não volta a mostrar "tocando" e "tocar" recomeça o parágrafo em vez de retomar.
    @Volatile private var trechoFalhou = false
    // Identifica a reprodução corrente. play() incrementa; a limpeza no `finally` de uma
    // reprodução CANCELADA (que só roda quando a síntese em andamento devolve o controle, às vezes
    // segundos depois) não pode apagar o estado da reprodução nova — era o que fazia o destaque
    // correr até o fim do parágrafo e as orações seguintes perderem o prefetch ao trocar de voz.
    private var geracaoDeReproducao = 0
    @Volatile private var oracaoCompletada: CompletableDeferred<Unit>? = null
    // Progresso de TEXTO dentro do parágrafo (oração atual → mapeamento para chars).
    private var oracaoCharsInicio = 0
    private var oracaoChars = 0
    private var paragrafoChars = 1
    private var trechoInicial = InicioDeFrase("", 0, null)
    private var palavraNaPausa: Int? = null

    internal val caractereNarrado: Int?
        get() = palavraNaPausa ?: _state.value.palavraAtual?.first
    private val antecipacao: AntecipacaoDeOracoes = AntecipacaoDeOracoes(
        context,
        coroutineScope,
        AntecipacaoDeOracoes.Callbacks(
            paragrafos = { paragraphs },
            indiceAtual = { currentIndex },
            progressoAtual = { _state.value.progressPct },
            multiplicadorVelocidade = { speedMultiplier },
            oracoesDoParagrafo = { texto, voz -> oracoesDoParagrafo(texto, voz) },
            planoDoParagrafo = { indice, vozNarrador ->
                reproducaoPorFalantes.planoDoParagrafo(indice, vozNarrador)
            },
            aguardarOracoesPendentes = { reproducaoPorOracoes.aguardarPendentes() },
            obterParagrafoPrefetch = { indice -> prefetchParagrafos.obter(indice) },
            registrarParagrafoPrefetch = { indice, audio -> prefetchParagrafos.registrar(indice, audio) },
            removerParagrafosPrefetchOnde = { descartar -> prefetchParagrafos.removerOnde(descartar) },
            modoEconomiaBateria = { emEconomiaDeBateria() }
        )
    )

    private fun emEconomiaDeBateria(): Boolean = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }.getOrDefault(false)

    init {
        initializeEngine()
        preAquecerKokoroSeConfigurado()
        // Espelha o estado deste manager (quando ativo) para o bridge, alimentando os
        // indicadores in-app fora da ReaderActivity. index == -1 → null (esconde o indicador).
        coroutineScope.launch {
            _state.collect { st ->
                if (GuidedPlaybackBridge.manager === this@GuidedPlayerManager) {
                    GuidedPlaybackBridge.activeState.value = if (st.index >= 0) st else null
                }
            }
        }
        // Fade-out nos últimos segundos da soneca, em vez de corte seco de volume — só quando
        // esta é a sessão vigente (evita instância substituída mexer no player ativo de outra).
        coroutineScope.launch {
            SleepTimerManager.volumeFactor.collect { fator ->
                if (GuidedPlaybackBridge.manager === this@GuidedPlayerManager) {
                    try { playerEngine?.setVolume(fator) } catch (e: Exception) { Log.w(TAG, "Falha ao aplicar o fade da soneca", e) }
                }
            }
        }
    }

    /** Aplica já o timbre salvo nas preferências ao áudio em reprodução (diálogo de timbre). */
    fun aplicarTimbre() {
        perfil.aplicarTimbre()
    }

    private fun initializeEngine() {
        // Congela a barra na posição real antes de trocar o motor (o player antigo ainda responde aqui).
        publicarTrecho(tocando = false)
        playerEngine?.release()
        // A preferência é lida aqui, a cada motor novo: a troca não acontece no meio de um trecho.
        playerEngine = FabricaDePlayer.criar(context, appPrefs.playerAudioTrack)
        perfil.aplicarTimbre()
        // Motor novo a cada parágrafo: herda o volume do fade da soneca em curso (o motor novo começaria em 1.0).
        if (GuidedPlaybackBridge.manager === this) playerEngine?.setVolume(SleepTimerManager.volumeFactor.value)
        val playerDaGeracao = playerEngine
        playerDaGeracao?.setCompletionListener {
            // Proteção defensiva (não há falha vista em produção): o fim de um áudio não pode republicar o trecho
            // nem avançar a leitura quando a sessão já foi encerrada (stop() zera o índice) ou quando o player
            // é de outra geração (cada play() cria um player novo, e o antigo pode terminar depois).
            if (currentIndex < 0 || playerEngine !== playerDaGeracao) return@setCompletionListener
            if (transicoesDaNarracao != null) {
                fimDoTrechoNs = System.nanoTime()
            }
            palavrasDoTrecho = emptyList()
            _state.update { if (it.palavraAtual != null) it.copy(palavraAtual = null) else it }
            // O trecho acabou: a barra fica no fim, inclusive na pausa entre frases e na síntese da próxima.
            publicarTrecho(tocando = false, terminou = true)
            // Modo oração: o fim do áudio da oração acorda o loop para tocar a próxima
            // (em vez de avançar o parágrafo, que só acontece com a sequência completa).
            val completarOracao = oracaoCompletada
            if (modoOracoes && completarOracao != null) {
                completarOracao.complete(Unit)
            } else {
                aoTerminarParagrafoInteiro()
            }
        }
        playerDaGeracao?.setErrorListener { erroCru ->
            if (playerEngine === playerDaGeracao) transicoesDaNarracao?.invalidar()
            Log.e(TAG, "Player error: $erroCru")
            CrashLogWriter.log(null, "GuidedPlayerManager.playerError", message = erroCru)
            trechoFalhou = true
            palavrasDoTrecho = emptyList()
            stopProgressPolling()
            publicarTrecho(tocando = false)
            // O texto cru do player fica só no log; a barra mostra uma mensagem traduzida.
            _state.update {
                it.copy(
                    isPlaying = false, isLoading = false, progressPct = 0f,
                    palavraAtual = null,
                    error = context.getString(R.string.erro_guiada_trecho_nao_tocou)
                )
            }
            // Libera a espera da oração (o laço confere trechoFalhou e para); sem isso ficava parado para sempre.
            oracaoCompletada?.complete(Unit)
        }
    }

    /**
     * Kokoro carrega uma sessão ORT de ~114MB no processo `:sherpa` só na 1ª síntese — sem
     * isso, o primeiro play() da leitura guiada paga esse custo (bind ao processo + carregar
     * o modelo) no caminho crítico, e o usuário percebe como demora pra começar a tocar.
     * Dispara em background uma síntese mínima descartável assim que o manager é criado
     * (ReaderActivity abre bem antes do usuário apertar play, dando tempo de sobra pro
     * carregamento terminar antes do 1º play() real). Só roda quando a voz/motor
     * configurados no momento JÁ SÃO kokoro e o bundle já foi baixado — nunca dispara
     * download (contrato do KokoroModelManager) nem toca nos outros motores (edge/gemini/
     * onnx/elevenlabs/android inalterados). Qualquer falha aqui é silenciosa: a 1ª síntese
     * real tenta normalmente e reporta o erro de verdade, se houver.
     */
    private fun preAquecerKokoroSeConfigurado() {
        coroutineScope.launch {
            val (voz, motor) = vozEMotorAtuais()
            if (VoiceCatalog.effectiveEngine(voz, motor) != "kokoro") return@launch
            // Vozes Paradee usam seu próprio pacote (`paradee-ptbr` ou `paradee-v13`), não o bundle Kokoro.
            val prontoParaSintese = if (com.jonjonesbr.audiobookgen.tts.ParadeeVozes.ehParadee(voz)) {
                com.jonjonesbr.audiobookgen.tts.ParadeeModelManager.isProntoParaVoz(context, voz)
            } else if (com.jonjonesbr.audiobookgen.tts.TinyVocaVozes.ehTinyVoca(voz) ||
                com.jonjonesbr.audiobookgen.tts.KittenVozes.ehKitten(voz)
            ) {
                // Tiny-Voca e KittenTTS 2 têm pacotes próprios e sessão em processo isolado.
                return@launch
            } else {
                com.jonjonesbr.audiobookgen.tts.KokoroModelManager.isReady(context)
            }
            if (!prontoParaSintese) return@launch
            withContext(Dispatchers.IO) {
                val tmp = File(context.cacheDir, "kokoro_preaquecimento_${System.nanoTime()}.wav")
                try {
                    com.jonjonesbr.audiobookgen.tts.KokoroTtsEngine(context)
                        .synthesize(TEXTO_PRE_AQUECIMENTO_KOKORO, voz, tmp)
                } catch (e: Exception) {
                    Log.w(TAG, "Pré-aquecimento do kokoro falhou (sem impacto na síntese real)", e)
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        val ritmo = RitmoDoProgresso {
            telaAcesa() && (!VisibilidadeDoApp.monitorado || VisibilidadeDoApp.appVisivel)
        }
        progressJob = coroutineScope.launch {
            // Intervalo que acabou de ser esperado: é o que o tick credita nas estatísticas. O 1º credita meio
            // intervalo, que compensa em média a parte final perdida quando o trecho acaba entre dois ticks.
            var esperado = ritmo.proximo() / 2
            while (isActive) {
                if (playerEngine?.isPlaying() == true) {
                    atualizarProgresso()
                    registrarTickDeEscuta(esperado)
                }
                esperado = ritmo.proximo()
                delay(esperado)
            }
        }
    }

    /** Lê posição e duração do player e publica o progresso e a palavra do instante. */
    private fun atualizarProgresso() {
        val engine = playerEngine ?: return
        val pos = engine.getCurrentPosition()
        val dur = engine.getDuration()
        if (dur <= 0) return
        val pctBruto = pos.toFloat() / dur.toFloat()
        // No modo oração, o arquivo tocando é só um TRECHO do parágrafo:
        // mapeia o progresso do áudio para a posição de TEXTO dentro do
        // parágrafo inteiro (oracaoCharsInicio/oracaoChars), pro destaque/
        // scroll da leitura guiada acompanharem sem "pular" entre trechos.
        val pct = if (modoOracoes) {
            val base = oracaoCharsInicio.toFloat() / paragrafoChars
            base + (oracaoChars.toFloat() / paragrafoChars) * pctBruto
        } else {
            pctBruto
        }
        val palavras = palavrasDoTrecho
        val palavra = if (palavras.isNotEmpty()) {
            MapeadorPalavraEdge.palavraNoInstante(palavras, pos.toLong())
        } else {
            null
        }
        val pctFinal = trechoInicial.progresso(pct).coerceIn(0f, 1f)
        val palavraNoLivro = trechoInicial.palavra(palavra)
        _state.update {
            if (it.progressPct == pctFinal && it.palavraAtual == palavraNoLivro) it
            else it.copy(progressPct = pctFinal, palavraAtual = palavraNoLivro)
        }
    }

    /** Tela acesa segundo o sistema. Sem como perguntar, conta como acesa: o pior caso é o polling de 50 ms. */
    private fun telaAcesa(): Boolean =
        runCatching { (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive }
            .getOrNull() ?: true

    /** Acumula o tempo [ms] realmente tocando e credita minutos inteiros nas estatísticas. */
    private fun registrarTickDeEscuta(ms: Long) {
        val minutos = contadorDeEscuta.somar(ms)
        if (minutos > 0) StatsStore.registrarMinutosOuvidos(context, minutos)
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
        _state.update { it.copy(progressPct = 0f, palavraAtual = null) }
    }

    fun guardarInicioSoneca(visivel: Int? = null) {
        val indice = currentIndex.takeIf { it in paragraphs.indices } ?: visivel ?: return
        val texto = paragraphs.getOrNull(indice)?.texto ?: return
        SleepTimerManager.registrarInicio(caminhoArquivo, guiada = true) {
            appPrefs.salvarInicioSonecaGuiada(caminhoArquivo, AppPrefs.InicioGuiada(indice, texto.hashCode()))
        }
    }

    fun inicioSoneca(): Int? {
        val inicio = appPrefs.inicioSonecaGuiada(caminhoArquivo)
        if (inicio == null || paragraphs.isEmpty()) return null
        // O texto pode ter sido limpo desde a ativação. Reencontra o parágrafo sem gravar seu conteúdo.
        val estimado = inicio.indice.coerceIn(paragraphs.indices)
        return maisPerto(TextosDosParagrafos(paragraphs), estimado) { it.hashCode() == inicio.hashTexto }
    }

    fun setParagraphs(newParagraphs: List<Paragrafo>, capitulos: List<Capitulo> = emptyList()) {
        atualizarCapitulosDaTransicao(newParagraphs, capitulos)
        // Idempotente: se o conteúdo é o mesmo (ex.: reconexão ao reabrir o leitor), apenas
        // atualiza as referências sem limpar o prefetch já em andamento nem o índice atual.
        val mesmoConteudo = newParagraphs === paragraphs || (newParagraphs.size == paragraphs.size &&
            newParagraphs.indices.all { newParagraphs[it].texto == paragraphs[it].texto })
        if (!mesmoConteudo) {
            // Um prefetch em andamento lê `paragraphs`/índices da lista antiga (dentro do
            // mutex) — sem cancelar aqui, ele segue rodando sobre a lista nova assim
            // que ela for atribuída abaixo, podendo estourar bounds ou gravar cache com
            // texto/índice que não correspondem mais ao conteúdo vigente.
            prefetchParagrafos.cancelarELimpar()
            // Os índices mudam no remapeamento: a antecipação em voo apontaria para parágrafos errados.
            antecipacao.limpar()
            // Reabrir o leitor (notificação, mini-player) recarrega o texto, primeiro bruto e depois
            // limpo: os índices mudam. Antes o índice era zerado (-1) e, ao fim do parágrafo, next()
            // recomeçava o livro do início. Agora reencontra o mesmo parágrafo na lista nova.
            val anterior = currentIndex
            currentIndex = remapearIndice(
                TextosDosParagrafos(paragraphs), TextosDosParagrafos(newParagraphs), anterior, textoAncora
            )
            if (currentIndex >= 0 && _state.value.index == anterior) {
                _state.update { it.copy(index = currentIndex) }
            }
            // Sem isso, minutos acumulados do livro anterior eram creditados às estatísticas
            // do livro novo assim que o tick de escuta cruzasse o próximo minuto inteiro.
            contadorDeEscuta.zerar()
            com.jonjonesbr.audiobookgen.tts.VocabularioDoLivro.registrar(
                context, "leitura", newParagraphs
            )
        }
        this.paragraphs = newParagraphs
    }

    /**
     * Onde fica, em [novos], o parágrafo [indice] de [antigos]. Procura, nesta ordem, o texto [ancora] (o parágrafo
     * que play() começou a ler) e o texto antigo; primeiro iguais, depois iguais ignorando espaços, pontuação e
     * maiúsculas (a limpeza costuma mexer só nisso); entre vários, o mais perto da mesma proporção do livro. Sem
     * nenhum, a própria proporção. -1 quando [indice] já era inválido.
     */
    internal fun remapearIndice(antigos: List<String>, novos: List<String>, indice: Int, ancora: String? = null): Int {
        if (indice !in antigos.indices || novos.isEmpty()) return -1
        val estimado = (indice.toLong() * novos.size / antigos.size).toInt().coerceIn(0, novos.lastIndex)
        val alvos = listOfNotNull(ancora, antigos[indice]).distinct()
        for (alvo in alvos) {
            maisPerto(novos, estimado) { it == alvo }?.let { return it }
        }
        for (alvo in alvos) {
            val normalizado = normalizarParaComparar(alvo)
            if (normalizado.isNotEmpty()) {
                maisPerto(novos, estimado) { normalizarParaComparar(it) == normalizado }?.let { return it }
            }
        }
        return estimado
    }

    /** Começa na posição provável. No empate vale a anterior, como na busca desde o começo. */
    private inline fun maisPerto(novos: List<String>, estimado: Int, aceita: (String) -> Boolean): Int? {
        for (distancia in 0..maxOf(estimado, novos.lastIndex - estimado)) {
            val antes = estimado - distancia
            val depois = estimado + distancia
            val encontrado = when {
                antes >= 0 && aceita(novos[antes]) -> antes
                distancia > 0 && depois <= novos.lastIndex && aceita(novos[depois]) -> depois
                else -> null
            }
            if (encontrado != null) return encontrado
        }
        return null
    }

    private fun normalizarParaComparar(texto: String): String =
        texto.lowercase().filter { it.isLetterOrDigit() }

    fun setSpeakerAttribution(result: SpeakerAttributionResult?) {
        transicoesDaNarracao?.invalidar()
        reproducaoPorFalantes.definirAtribuicao(result)
        if (caminhoArquivo.isNotBlank()) {
            reproducaoPorFalantes.vozesAtivas = appPrefs.vozesPersonagensAtivas(caminhoArquivo)
        }
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
    }

    /** Alterna em tempo real entre vozes dos personagens e só narrador, preservando o elenco salvo. */
    fun definirVozesDePersonagensAtivas(ativo: Boolean) {
        transicoesDaNarracao?.invalidar()
        reproducaoPorFalantes.vozesAtivas = ativo
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
        cancelarPreparo()
    }

    private fun agendarProximoComNarrador(ritmo: Int) {
        val (vozNarrador, motorNarrador) = vozEMotorAtuais()
        val motorEfetivoNarrador = VoiceCatalog.effectiveEngine(vozNarrador, motorNarrador)
        if (usaPipelineDeOracoes(motorEfetivoNarrador)) {
            val synthesizerNarrador = com.jonjonesbr.audiobookgen.tts.TtsSynthesizer.para(
                motorEfetivoNarrador, context, pythonUseCase, caminhoArquivo
            ) { getOnnxEngine() }
            antecipacao.agendarProximo(vozNarrador, motorEfetivoNarrador, ritmo, synthesizerNarrador)
        } else {
            prefetchParagrafos.agendar(currentIndex + 1)
        }
    }

    fun play(index: Int, saltoDeCapitulo: Boolean = false, inicioFrase: Int = 0) {
        iniciarParagrafo(index, automatico = false, saltoDeCapitulo = saltoDeCapitulo, inicioFrase = inicioFrase)
    }

    // Fluxo sequencial existente: configuração, síntese, reprodução e publicação de erro.
    @Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount")
    private fun iniciarParagrafo(
        index: Int, automatico: Boolean, saltoDeCapitulo: Boolean = false, inicioFrase: Int = 0
    ) {
        comandosDeReproducao++
        if (automatico) avancosAutomaticos++
        // Já liberado (ex.: leitor antigo ainda na pilha depois de outro livro tocar): o escopo cancelado
        // nunca rodaria o playJob e a barra ficaria presa em "carregando".
        if (!coroutineScope.isActive) return
        if (paragraphs.isEmpty()) return
        if (index < 0 || index >= paragraphs.size) return
        
        // Toque em parágrafo ou "anterior" durante a troca de livro: vale a escolha da pessoa.
        fila.cancelarTroca()
        currentIndex = index
        textoAncora = paragraphs[index].texto
        palavraNaPausa = null
        playJob?.cancel()
        pausaDaLeitura.limpar()
        trechoFalhou = false
        geracaoDeReproducao++
        if (transicoesDaNarracao != null) {
            conferirConfigDaTransicao()
            transicoesDaNarracao.preparar(posicaoDaNarracao(), automatico, saltoDeCapitulo)
        }
        // Zera já o estado da sequência anterior: a nova assume o controle agora.
        modoOracoes = false
        oracaoCompletada = null
        palavrasDoTrecho = emptyList()
        _state.update { GuidedState(index, isPlaying = false, isLoading = true) }

        // Soneca ativa de outra sessão (outro livro, ou ligada pelo audiobook): re-atrela à sessão nova na
        // hora e deixa pendente a pergunta de manter (a tela mostra). Só vale quando esta sessão passa a ser
        // a vigente (o bridge ainda aponta para outra, ou para nenhuma): o avanço automático do próprio manager
        // também chama play(), e aí não pode roubar a soneca que foi ligada para outro livro (ex.: no leitor
        // B, com A tocando no fundo). A fila "Ler tudo" troca de livro no mesmo manager, então também não entra.
        val sessaoNova = GuidedPlaybackBridge.manager !== this
        val sonecaDeOutraSessao = sonecaPedeConfirmacaoNaTroca(
            SleepTimerManager.isActive, SleepTimerManager.armedToken, sessionToken
        )
        if (sessaoNova && sonecaDeOutraSessao) SleepTimerManager.assumirSessaoNova(sessionToken)
        // Leitura guiada e audiobook nunca ficam abertos juntos.
        AudioPlayerService.fecharSeAberto()
        // Outro livro ainda em leitura guiada (aberto antes deste e deixado tocando): só agora ele para, porque o
        // usuário pediu para ouvir este. Um player por vez.
        GuidedPlaybackBridge.manager?.takeIf { it !== this }?.release()
        // Mantém o processo vivo em 2º plano e exibe a notificação de mídia (#4).
        // activate() publica manager+token+trackName+caminho numa única escrita atômica.
        GuidedPlaybackBridge.activate(this, trackName, caminhoArquivo)
        // O estado de "foreground ativo" mora no próprio serviço (companion volátil), não
        // numa instância do manager — cada troca de livro cria um GuidedPlayerManager novo,
        // e um campo de instância aqui resetaria implicitamente a cada troca, disparando
        // start() de novo mesmo com o serviço já rodando. Ver GuidedReadingService.ativo.
        // Serviço vivo mas preso a outra sessão (livro anterior): pede para acompanhar esta.
        if (!GuidedReadingService.ativo || GuidedReadingService.tokenObservado != sessionToken) {
            runCatching { GuidedReadingService.start(context) }
                .onFailure { CrashLogWriter.log(it, "GuidedPlayerManager.iniciarServico") }
        }

        // Re-initialize engine in case of engine preferences change
        initializeEngine()

        // O avanço automático pode aproveitar o Edge ainda em andamento. Saltos nunca esperam.
        if (!automatico) prefetchParagrafos.cancelar()
        reproducaoPorOracoes.cancelarPendentes()
        // Prioridade absoluta ao salto manual do usuário: encerra imediatamente antecipações de outros índices.
        if (!automatico) {
            antecipacao.cancelarExceto(index)
        }

        playJob = coroutineScope.launch {
            inicioDoPlayNs = System.nanoTime()
            val ritmo = appPrefs.ritmo
            val speedVal = ritmo / RITMO_BASE

            val (vozNarrador, motorNarrador) = vozEMotorAtuais()
            conferirConfigDaTransicao()
            registrarConfigDaLeituraUmaVez(vozNarrador, motorNarrador)

            val motorEfetivoNarrador = VoiceCatalog.effectiveEngine(vozNarrador, motorNarrador)

            try {
                val paragrafoAtual = paragraphs[index]
                if (tipoEfetivoDe(paragrafoAtual) == TipoParagrafo.SEPARADOR) {
                    prefetchParagrafos.cancelar()
                    val pausaSeparador = PausasNaturais.pausaDeSeparador(
                        speedVal * speedMultiplier, fator = appPrefs.estiloDeRitmo.fator
                    )
                    _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                    agendarProximoComNarrador(ritmo)
                    delay(pausaSeparador.toLong())
                    aguardarRetomada()
                    if (currentIndex == index) onPlaybackCompleted()
                    return@launch
                }
                trechoInicial = iniciarNaFrase(
                    paragrafoAtual.texto, inicioFrase, reproducaoPorFalantes.planoMultiVoz(index, vozNarrador)
                )
                val paragraphText = trechoInicial.texto
                val voicePlan = trechoInicial.falas
                if (voicePlan != null) {
                    prefetchParagrafos.cancelar()
                    if (usaPipelineDeOracoes(motorEfetivoNarrador)) {
                        antecipacao.prepararParaTocar(index, vozNarrador, ritmo)
                    }
                    reproducaoPorFalantes.tocar(
                        PedidoPorFalantes(
                            segments = voicePlan,
                            paragraphText = paragraphText,
                            narratorVoice = vozNarrador,
                            fallbackEngine = motorEfetivoNarrador,
                            ritmo = ritmo,
                            speedVal = speedVal,
                            paragraphIndex = index
                        )
                    )
                    return@launch
                }

                val vozPersonagem = reproducaoPorFalantes.vozUnicaDePersonagem(index, vozNarrador)
                val perfilPersonagem = reproducaoPorFalantes.perfilUnicoDePersonagem(index, vozNarrador)
                val ehVozDePersonagem = vozPersonagem != null || perfilPersonagem != null
                val voz = vozPersonagem ?: vozNarrador
                val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motorNarrador)
                if (automatico) {
                    prefetchParagrafos.concluirNaVirada(index, motorEfetivo, voz, ritmo, paragraphText)
                }
                val synthesizer = com.jonjonesbr.audiobookgen.tts.TtsSynthesizer.para(
                    motorEfetivo, context, pythonUseCase, caminhoArquivo
                ) { getOnnxEngine() }

                // O handoff pode ainda estar sintetizando quando o áudio anterior acaba.
                // Consome esse lote antes de consultar os caches, sem duplicar a síntese
                // nem cancelar a segunda oração ao disparar o handoff seguinte.
                if (usaPipelineDeOracoes(motorEfetivo)) {
                    antecipacao.prepararParaTocar(index, vozNarrador, ritmo)
                }

                // Toca o parágrafo como sequência de orações sintetizadas em pipeline (a
                // seguinte sintetiza enquanto a atual toca) em vez de esperar o parágrafo
                // inteiro. Kokoro (RTF > 1) precisa disso pra não ficar em silêncio por
                // dezenas de segundos entre blocos; Supertonic (RTF ~0,57, mais rápido que
                // tempo real) não tem esse déficit, mas o pedido do usuário é a narração
                // contínua por frase (com as pausas naturais entre elas)
                // em vez de blocos de parágrafo inteiro. Orações muito curtas são agrupadas
                // na seguinte (rajada de unidades minúsculas deixava o pipeline sem áudio
                // pronto — silêncio a cada ponto final).
                val oracoes = if (usaPipelineDeOracoes(motorEfetivo)) {
                    oracoesDoParagrafo(paragraphText, voz)
                } else {
                    emptyList()
                }
                if (oracoes.size > 1) {
                    // Consome a 1ª oração pré-sintetizada durante o parágrafo ANTERIOR (se a
                    // voz/ritmo/texto ainda conferem) — a virada de parágrafo não espera síntese.
                    val primeiro = oracoes.first()
                    antecipacao.consumirPrimeiraOracao(index, voz, ritmo, primeiro.textoParaSintese)?.let {
                        reproducaoPorOracoes.registrarCache(0, it)
                        Log.d(TAG, "Usando 1ª oração pré-sintetizada do parágrafo $index")
                    }
                    val segundo = oracoes.getOrNull(1)
                    antecipacao.consumirSegundaOracao(index, voz, ritmo, segundo?.textoParaSintese)?.let {
                        reproducaoPorOracoes.registrarCache(1, it)
                        Log.d(TAG, "Usando 2ª oração pré-sintetizada do parágrafo $index")
                    }
                    reproducaoPorOracoes.tocar(
                        PedidoPorOracoes(
                            oracoes = oracoes,
                            paragraphText = paragraphText,
                            voz = voz,
                            ritmo = ritmo,
                            speedVal = speedVal,
                            synthesizer = synthesizer,
                            velocidadeDaReserva = speedVal * speedMultiplier,
                            aplicarTomDasFalas = !ehVozDePersonagem,
                            perfilVozPersonagem = perfilPersonagem
                        )
                    )
                    return@launch
                }

                val textHash = paragraphText.hashCode()
                val cachedPrefetch = prefetchParagrafos.buscar(index, voz, ritmo, textHash)?.path

                val divisaoInicioRapido = if (motorEfetivo == MotorTts.EDGE.id && cachedPrefetch == null) {
                    InicioRapidoEdge.dividir(paragraphText)
                } else {
                    null
                }
                if (divisaoInicioRapido != null) {
                    inicioRapidoEdge.tocar(
                        PedidoInicioRapido(
                            index,
                            paragraphText,
                            divisaoInicioRapido,
                            voz,
                            ritmo,
                            speedVal,
                            synthesizer,
                            perfilPersonagem
                        )
                    )
                    return@launch
                }

                val audioPath = cachedPrefetch ?: withContext(Dispatchers.IO) {
                    synthesizer.synthesize(paragraphText, voz, ritmo) ?: if (ehVozDePersonagem) {
                        Log.w(TAG, "Voz do personagem indisponível; usando narrador no parágrafo $index")
                        com.jonjonesbr.audiobookgen.tts.TtsSynthesizer.para(
                            motorEfetivoNarrador, context, pythonUseCase, caminhoArquivo
                        ) { getOnnxEngine() }.synthesize(paragraphText, vozNarrador, ritmo)
                    } else {
                        null
                    }
                }

                if (audioPath != null) {
                    val audioFile = File(audioPath)
                    if (audioFile.exists()) {
                        Log.d(TAG, "Playing paragraph $index: $audioPath")
                        palavrasDoTrecho = carregarPalavrasEdge(motorEfetivo, audioFile, paragraphText, 0)
                        currentBaseSpeed = speedVal
                        aguardarRetomada()
                        val fatorFala = if (ehVozDePersonagem) {
                            perfil.aplicarTimbreDoPersonagem(perfilPersonagem)
                        } else {
                            perfil.aplicarTimbreDoTrecho(
                                perfil.partesParaTomDasFalas(paragraphText),
                                0,
                                paragraphText.length,
                                paragraphText.length
                            )
                        }
                        trechoFalhou = false
                        tocarTrecho(audioFile, speedVal * speedMultiplier * fatorFala, paragraphText)
                        // Erro ao começar o trecho: o estado já mostra o erro; não sobrescreve com "tocando".
                        if (trechoFalhou) return@launch
                        registrarInicioDeParagrafo("unico", if (cachedPrefetch != null) "pronto" else "direta")
                        // currentIndex, não o argumento: se o texto foi trocado (bruto → limpo) durante a síntese,
                        // o índice foi remapeado e o marcador tem de seguir o parágrafo que está tocando.
                        _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                        startProgressPolling()
                        
                        // Unidade única local não passa pelo loop de orações: inicia aqui
                        // o mesmo handoff, aproveitando o áudio atual para preparar o próximo.
                        agendarProximoComNarrador(ritmo)
                    } else {
                        transicoesDaNarracao?.invalidar()
                        _state.update {
                            GuidedState(
                                index,
                                isPlaying = false,
                                isLoading = false,
                                error = context.getString(R.string.erro_arquivo_audio_nao_encontrado)
                            )
                        }
                    }
                } else {
                    // synthesize() retornou null sem lançar exceção (ex.: timeout do motor,
                    // voz não encontrada) — registra mesmo assim, senão a causa raiz só aparece
                    // no logcat e nunca chega ao arquivo de log que o usuário consegue enviar.
                    transicoesDaNarracao?.invalidar()
                    val motivo = synthesizer.ultimoErro() ?: "motivo desconhecido"
                    CrashLogWriter.log(
                        null, "play",
                        "Falha ao sintetizar: index=$index, voz=$voz, motor=$motorEfetivo, motivo=$motivo"
                    )
                    _state.update {
                        GuidedState(
                            index, isPlaying = false, isLoading = false,
                            error = context.getString(TtsErrorMapper.toUserMessageRes(motivo))
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                transicoesDaNarracao?.invalidar()
                Log.e(TAG, "Error in play workflow", e)
                CrashLogWriter.log(e, "play", "index=$index, voz=$vozNarrador, motor=$motorEfetivoNarrador")
                _state.update {
                    GuidedState(
                        index, isPlaying = false, isLoading = false,
                        error = context.getString(TtsErrorMapper.toUserMessageRes(e.message ?: ""))
                    )
                }
            }
        }
    }

    /**
     * Libera áudios pré-sintetizados em memória sob pressão do sistema, preservando o parágrafo
     * em reprodução ou carregamento e o imediatamente seguinte para não causar corte audível nem
     * mudança de estado.
     */
    fun soltarCacheEmMemoria() {
        val st = _state.value
        val ativo = (st.isPlaying || st.isLoading) && st.index >= 0
        if (!ativo) {
            antecipacao.limpar()
            prefetchParagrafos.limpar()
            reproducaoPorOracoes.limparCache()
            return
        }
        val manterAte = st.index + 1
        prefetchParagrafos.removerOnde { chave, _ -> chave < st.index || chave > manterAte }
        antecipacao.soltarForaDaJanela(st.index)
    }

    internal fun popularCacheParaTeste(
        indicesPrefetch: List<Int>,
        indiceAtivo: Int = -1,
        tocando: Boolean = false
    ) {
        prefetchParagrafos.limpar()
        antecipacao.limparParaTeste()
        reproducaoPorOracoes.limparCache()
        val ritmoTeste = RITMO_BASE.toInt()
        indicesPrefetch.forEach { idx ->
            prefetchParagrafos.registrar(idx, PrefetchedAudio("/tmp/p$idx.wav", "voz", ritmoTeste, idx))
            antecipacao.registrarPrimeiraOracaoParaTeste(
                idx,
                PrefetchedAudio("/tmp/o1_$idx.wav", "voz", ritmoTeste, idx)
            )
        }
        reproducaoPorOracoes.registrarCache(0, PrefetchedAudio("/tmp/oracao0.wav", "voz", ritmoTeste, 0))
        _state.value = GuidedState(index = indiceAtivo, isPlaying = tocando, isLoading = false)
    }

    internal fun indicesEmCacheParaTeste(): Set<Int> = prefetchParagrafos.indices()

    internal fun temOracoesEmCacheParaTeste(): Boolean = reproducaoPorOracoes.temCache()

    internal fun modoOracoesParaTeste(): Boolean = modoOracoes

    // Marcas de tempo do diagnóstico (APK de teste): quando o parágrafo foi pedido e quando o anterior acabou.
    private var inicioDoPlayNs = 0L
    private var fimDoParagrafoAnteriorNs = 0L
    private var configDaLeituraRegistrada = false
    private var inicioDoTrechoNs: Long? = null
    private var fimDoTrechoNs: Long? = null
    private var configDaTransicao: ConfigDaTransicao? = null
    private var capitulosDaTransicao: List<Capitulo> = emptyList()

    private data class ConfigDaTransicao(
        val vozEMotor: Pair<String, String>,
        val ritmo: Int,
        val velocidade: Float,
        val estilo: EstiloDeRitmo
    )

    private fun atualizarCapitulosDaTransicao(novosParagrafos: List<Paragrafo>, capitulos: List<Capitulo>) {
        val transicoes = transicoesDaNarracao ?: return
        if (novosParagrafos != paragraphs || capitulos != capitulosDaTransicao) transicoes.invalidar()
        capitulosDaTransicao = capitulos
    }

    private fun posicaoDaNarracao(): PosicaoDaNarracao {
        val indice = NavegacaoCapitulos.indiceDoCapitulo(capitulosDaTransicao, currentIndex)
        // O índice no parágrafo pode ter vindo do valor padrão 0 da extração. Exige um intervalo conhecido.
        val intervalo = capitulosDaTransicao.getOrNull(indice)
        val capitulo = indice.takeIf { intervalo != null && currentIndex <= intervalo.indiceParagrafoFim }
        return PosicaoDaNarracao(currentIndex, capitulo, geracaoDeReproducao, comandosDeReproducao)
    }

    private fun conferirConfigDaTransicao() {
        val transicoes = transicoesDaNarracao ?: return
        val atual = ConfigDaTransicao(vozEMotorAtuais(), appPrefs.ritmo, speedMultiplier, appPrefs.estiloDeRitmo)
        if (configDaTransicao != atual) transicoes.invalidar()
        configDaTransicao = atual
    }

    private fun registrarFimAntesDaPausa(pausaPlanejadaMs: Int?) {
        val transicoes = transicoesDaNarracao ?: return
        val fimNs = fimDoTrechoNs ?: return
        conferirConfigDaTransicao()
        transicoes.terminar(posicaoDaNarracao(), fimNs, pausaPlanejadaMs)
    }

    private fun registrarTransicaoDeParagrafo(origem: String) {
        val inicioNs = inicioDoTrechoNs ?: return
        conferirConfigDaTransicao()
        val medida = transicoesDaNarracao?.iniciar(posicaoDaNarracao(), inicioNs) ?: return
        val campos: List<Pair<String, Any?>> = listOf(
            "tipo" to medida.tipo.id, "intervalo_ms" to medida.intervaloMs,
            "pausa_ms" to medida.pausaMs, "origem" to origem
        ) + listOfNotNull(medida.excessoMs?.let { "excesso_ms" to it })
        DiagnosticoSintese.registrarCampos(context, "guiada.transicao", campos)
    }

    /**
     * Diagnóstico: o parágrafo começou a tocar. [caminho] é o jeito de tocar (oracoes ou unico) e [origem] diz se o
     * áudio já estava pronto ou foi sintetizado na hora. `desde_play_ms` é o custo de começar; `desde_fim_ms` é o
     * tempo desde o avanço do parágrafo anterior, que já vem depois da pausa final: é só o custo da virada,
     * sem a pausa.
     */
    private fun registrarInicioDeParagrafo(caminho: String, origem: String) {
        val agora = System.nanoTime()
        registrarTransicaoDeParagrafo(origem)
        val desdeFimMs = if (fimDoParagrafoAnteriorNs > 0L) {
            (agora - fimDoParagrafoAnteriorNs) / NS_POR_MS_DIAGNOSTICO
        } else {
            null
        }
        com.jonjonesbr.audiobookgen.util.DiagnosticoSintese.registrar(
            context, "guiada.inicio",
            "paragrafo" to currentIndex, "caminho" to caminho, "origem" to origem,
            "desde_play_ms" to (agora - inicioDoPlayNs) / NS_POR_MS_DIAGNOSTICO, "desde_fim_ms" to desdeFimMs
        )
    }

    /** Diagnóstico: as opções que mudam a velocidade, o tom ou a pausa do áudio, uma vez por leitura. */
    private fun registrarConfigDaLeituraUmaVez(voz: String, motor: String) {
        if (configDaLeituraRegistrada) return
        configDaLeituraRegistrada = true
        val audio = ajustesDeAudio()
        com.jonjonesbr.audiobookgen.util.DiagnosticoSintese.registrar(
            context, "guiada.config",
            "voz" to voz, "motor" to motor, "ritmo" to appPrefs.ritmo, "velocidade" to speedMultiplier,
            "passos" to appPrefs.supertonicSteps, "passosPocket" to appPrefs.pocketPassos,
            "estiloRitmo" to appPrefs.estiloDeRitmo.id, "fatorRitmo" to appPrefs.estiloDeRitmo.fator,
            "dialogosVivos" to appPrefs.dialogosVivos, "tom" to audio.tomMeiosTons,
            "tomFalas" to audio.tomNasFalasMeiosTons, "agudosDb" to audio.agudosDb,
            "player" to FabricaDePlayer.nome(appPrefs.playerAudioTrack)
        )
    }

    /** Pausado pelo usuário, pela soneca, pelo fone ou pelo foco de áudio (o laço está segurado). */
    val estaPausado: Boolean get() = pausaDaLeitura.ativa

    /**
     * Progresso (0 a 1) do parágrafo que está sendo narrado. Com a guiada pausada, o estado já voltou a 0
     * (stopProgressPolling), então devolve o valor guardado na pausa.
     */
    val progressoDoNarrado: Float
        get() = pausaDaLeitura.progresso ?: _state.value.progressPct

    /**
     * Conta tocar, pausar, retomar e parar, venham de onde vierem (tela, notificação, soneca, foco, chamada).
     * Quem pausa por conta própria (rb-24, PausaParaOuvir) guarda o valor e só retoma se nada mudou.
     */
    var comandosDeReproducao: Long = 0L
        private set

    // A virada de parágrafo enquanto as marcas são lidas não deve cancelar a troca solicitada.
    private var avancosAutomaticos = 0L
    internal val comandosSemAvancoAutomatico: Long get() = comandosDeReproducao - avancosAutomaticos

    fun pause() {
        comandosDeReproducao++
        transicoesDaNarracao?.invalidar()
        // A pausa guarda o progresso: com a tela apagada o último tick pode ter 500 ms de atraso. Lê o player agora.
        // Depois de um erro do player, não: o motor não pode mais ser lido.
        if (!trechoFalhou && playerEngine?.isPlaying() == true) atualizarProgresso()
        val iniciou = pausaDaLeitura.pausar(_state.value.progressPct) {
            !trechoFalhou && playerEngine?.isPlaying() == true
        }
        if (!iniciou) return
        palavraNaPausa = _state.value.palavraAtual?.first
        stopProgressPolling()
        playerEngine?.pause()
        publicarTrecho(tocando = false)
        _state.update { it.copy(isPlaying = false, error = null) }
    }

    fun resume() {
        comandosDeReproducao++
        transicoesDaNarracao?.invalidar()
        // Troca de livro em andamento: a pessoa tocou em "tocar" enquanto o próximo livro carrega. Não há o que
        // tocar ainda; a troca segue sozinha quando o livro abrir.
        if (trocandoDeLivro) {
            pausaDaLeitura.limpar()
            _state.update { it.copy(isPlaying = false, isLoading = true, error = null) }
            return
        }
        // Índice perdido (ex.: o conteúdo foi recarregado) com a leitura ainda na tela: recomeça o
        // parágrafo que o estado mostra, em vez de ignorar o toque em "tocar".
        val doEstado = _state.value.index
        if (currentIndex !in paragraphs.indices && doEstado in paragraphs.indices) {
            play(doEstado)
            return
        }
        // O player do trecho falhou: retomar não tem o que tocar. Recomeça o parágrafo (nova síntese).
        if (trechoFalhou && currentIndex in paragraphs.indices) {
            play(currentIndex)
            return
        }
        if (currentIndex >= 0 && currentIndex < paragraphs.size) {
            palavraNaPausa = null
            val retomarPlayer = pausaDaLeitura.retomarPlayer()
            if (retomarPlayer) playerEngine?.resume()
            publicarTrecho(tocando = retomarPlayer)
            AudioPlayerService.fecharSeAberto()
            _state.update { it.copy(isPlaying = true, error = null) }
            startProgressPolling()
        }
    }

    /** Segura o laço de reprodução enquanto o usuário mantém a pausa (não inicia a próxima unidade). */
    private suspend fun aguardarRetomada() {
        pausaDaLeitura.aguardarRetomada()
    }

    /** Para o áudio e os laços de síntese, sem mexer na sessão (bridge, estado, serviço). */
    private fun interromperAudio() {
        transicoesDaNarracao?.reiniciar()
        playJob?.cancel()
        pausaDaLeitura.limpar()
        stopProgressPolling()
        prefetchParagrafos.cancelar()
        reproducaoPorOracoes.cancelarPendentes()
        antecipacao.limpar()
        modoOracoes = false
        oracaoCompletada = null
        palavrasDoTrecho = emptyList()
        publicarTrecho(tocando = false)
        playerEngine?.stop()
    }

    /**
     * Encerra a sessão (index -1). Com [livroConcluido], avisa que o livro acabou: o serviço e a notificação se
     * encerram como sempre. Cancela também a troca para o próximo livro da fila, se houver uma em andamento.
     */
    fun stop(livroConcluido: Boolean = false) {
        comandosDeReproducao++
        fila.cancelarTroca()
        interromperAudio()
        // Sessão encerrada: a próxima começa sem a duração deste trecho.
        _trechoNaSessao.value = null
        currentIndex = -1
        reproducaoPorOracoes.zerarAtraso()
        if (GuidedPlaybackBridge.manager === this) {
            GuidedPlaybackBridge.deactivate(this)
            // Limpa explicitamente (com manager já nulo, o espelho do _state não dispararia).
            GuidedPlaybackBridge.activeState.value = null
        }
        // O GuidedReadingService encerra-se sozinho ao observar index == -1
        _state.update {
            GuidedState(-1, isPlaying = false, isLoading = false, progressPct = 0f, livroConcluido = livroConcluido)
        }
    }

    fun next() {
        avancarParagrafo(automatico = false)
    }

    private fun avancarParagrafo(automatico: Boolean) {
        // Sem leitura em curso (-1): "próximo" não tem de onde avançar; antes tocava o 1º parágrafo.
        if (currentIndex < 0) return
        // Livro seguinte da fila ainda carregando: o "próximo" da notificação não faz nada.
        if (trocandoDeLivro) return
        if (currentIndex < paragraphs.size - 1) {
            iniciarParagrafo(currentIndex + 1, automatico)
        } else {
            registrarFimDoLivro()
            if (filaSequencia.isNotEmpty()) fila.iniciarTroca() else stop(livroConcluido = true)
        }
    }

    /** Fim de todo livro, com fila ou não: conta como concluído e grava o último parágrafo como posição final. */
    private fun registrarFimDoLivro() {
        if (caminhoArquivo.isBlank() || paragraphs.isEmpty()) return
        StatsStore.registrarLivroConcluido(context, caminhoArquivo)
        appPrefs.salvarPosicaoLeitura(caminhoArquivo, paragraphs.lastIndex, paragraphs.size)
    }

    /** Põe o livro preparado para narrar, na mesma sessão. Não suspende: roda inteira na main thread. */
    private fun trocarDeLivro(livro: LivroDaFila) {
        // A análise de falantes do livro anterior não vale para os índices deste.
        reproducaoPorFalantes.definirAtribuicao(null)
        // Sem índice nem âncora do livro anterior: setParagraphs não remapeia a partir dele.
        currentIndex = -1
        textoAncora = null
        trackName = livro.titulo
        // O setter carrega voz, velocidade e perfil de áudio deste livro.
        caminhoArquivo = livro.caminho
        // Mesma migração da tela, antes de qualquer gravação com o total novo: a posição salva pode ter sido gravada
        // com outra divisão do PDF.
        MigracaoDaPosicao.migrarSePdf(context, livro.caminho, livro.texto.paragrafos.size)
        setParagraphs(livro.texto.paragrafos, livro.texto.capitulos)
        play(
            ReadingStartDetector.indiceParaFilaSequencia(
                appPrefs.posicaoLeitura(livro.caminho, -1), livro.texto.paragrafos.size, livro.texto.capitulos
            )
        )
    }

    fun previous() {
        if (currentIndex > 0) {
            play(currentIndex - 1)
        }
    }

    // ── Preparar capítulo (pré-renderização) ────────────────────────────────
    // Sintetiza com antecedência as unidades que a leitura guiada vai pedir (as MESMAS de play():
    // segmentos por personagem, orações ou parágrafo inteiro) e as deixa no cache de áudio em disco.
    // Depois disso a leitura só encontra arquivos prontos, sem esperar o motor. O preparo corre à frente da
    // leitura (rb-25): pula o que a leitura ao vivo já cobre, cede a vez quando ela sintetiza e, no Kokoro
    // (motor lento), só anda com a leitura parada, para não atrasar a fala.
    private val preparo: PreparoDeCapitulo = PreparoDeCapitulo(
        context,
        coroutineScope,
        PreparoDeCapitulo.Callbacks(
            ritmoAtual = { appPrefs.ritmo },
            vozAtual = { vozEMotorAtuais().first },
            estadoDaLeitura = { _state.value },
            leituraPausada = { estaPausado },
            leituraSintetizando = { leituraSintetizando() },
            criarSintetizador = { motor ->
                com.jonjonesbr.audiobookgen.tts.TtsSynthesizer.para(
                    motor, context, pythonUseCase, caminhoArquivo
                ) { getOnnxEngine() }
            },
            liberarGerenciador = { release() }
        )
    )

    /** A tela que iniciou o preparo já foi fechada: libera este gerenciador quando o preparo terminar. */
    var liberarAoFimDoPreparo: Boolean
        get() = preparo.liberarAoFim
        set(valor) { preparo.liberarAoFim = valor }

    /** Unidades (texto, voz) que [play] sintetizaria para o parágrafo [index] com a voz [voz]. */
    private fun unidadesDoParagrafo(index: Int, voz: String, motorEfetivo: String): List<Pair<String, String>> {
        val texto = paragraphs[index].texto
        if (texto.none { it.isLetterOrDigit() }) return emptyList()
        val plano = reproducaoPorFalantes.planoMultiVoz(index, voz)
        if (plano != null) return plano.map { it.text to it.voiceId }
        val vozEfetiva = reproducaoPorFalantes.vozUnicaDePersonagem(index, voz) ?: voz
        val motorDaVoz = VoiceCatalog.effectiveEngine(vozEfetiva, motorEfetivo)
        if (usaPipelineDeOracoes(motorDaVoz)) {
            // Mesma divisão de play() (com a entonação contínua), senão o preparo gera trechos que a leitura não usa.
            val oracoes = oracoesDoParagrafo(texto, vozEfetiva)
            if (oracoes.size > 1) return oracoes.map { it.textoParaSintese to vozEfetiva }
        }
        return listOf(texto to vozEfetiva)
    }

    /** Quantas unidades o preparo de [desde]..[ate] sintetizaria (para estimar e confirmar com o usuário). */
    fun contarUnidadesParaPreparo(desde: Int, ate: Int): Int {
        if (paragraphs.isEmpty()) return 0
        val (voz, motor) = vozEMotorAtuais()
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
        return (desde.coerceAtLeast(0)..ate.coerceAtMost(paragraphs.lastIndex))
            .sumOf { unidadesDoParagrafo(it, voz, motorEfetivo).size }
    }

    /** Motor lento: o preparo só anda com a leitura parada. Só para a nota da confirmação (rb-25). */
    fun preparoEsperaALeitura(): Boolean {
        val (voz, motor) = vozEMotorAtuais()
        return VoiceCatalog.effectiveEngine(voz, motor) == PreparoDeCapitulo.MOTOR_LENTO_PREPARO
    }

    /** Leitura ao vivo sintetizando agora (carregando, orações pendentes, handoff ou prefetch). Só na Main. */
    private fun leituraSintetizando(): Boolean {
        val estado = _state.value
        return estado.index >= 0 && (
            estado.isLoading || reproducaoPorOracoes.temPendentes() ||
                antecipacao.ativo() || prefetchParagrafos.ativo()
            )
    }

    fun preparandoCapitulo(): Boolean = preparo.ativo()

    fun cancelarPreparo() = preparo.cancelar()

    /** Começa a preparar os parágrafos [desde]..[ate]. [titulo] aparece na notificação. */
    fun prepararCapitulo(desde: Int, ate: Int, titulo: String) {
        if (paragraphs.isEmpty() || preparo.ativo()) return
        val ritmo = appPrefs.ritmo
        val (voz, motor) = vozEMotorAtuais()
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
        val indices = (desde.coerceAtLeast(0)..ate.coerceAtMost(paragraphs.lastIndex)).toList()
        val unidades = indices.flatMap { i -> unidadesDoParagrafo(i, voz, motorEfetivo).map { i to it } }
        preparo.iniciar(unidades, voz, ritmo, motorEfetivo, titulo)
    }

    /**
     * Pausa depois de um trecho (frase, oração ou fala). Sempre natural: varia com a pontuação, o tamanho da frase
     * e o fim do parágrafo (ver [PausasNaturais]), escalada pelo ritmo da narração ([EstiloDeRitmo.fator]). A troca
     * de estilo vale a partir da próxima pausa.
     */
    private fun pausaDepoisDe(
        trecho: String,
        paragrafo: String,
        fimDoParagrafo: Boolean,
        speedVal: Float
    ): Int {
        val velocidade = speedVal * speedMultiplier
        val fator = appPrefs.estiloDeRitmo.fator
        return when {
            fimDoParagrafo -> PausasNaturais.aposParagrafo(
                paragrafo, velocidade, fator = fator, tipo = tipoEfetivoDe(paragraphs.getOrNull(currentIndex))
            )
            else -> PausasNaturais.aposTrecho(trecho, velocidade, fator = fator)
        }
    }

    /**
     * Fim do áudio de um parágrafo tocado inteiro (Edge, Android, nuvem): espera a pausa de fim de parágrafo,
     * escalada pelo ritmo, antes de avançar — antes o seguinte começava colado. A espera vira o
     * [playJob]: tocar outro parágrafo ou parar a cancela, e pausar a segura (ver [aguardarRetomada]).
     */
    private fun aoTerminarParagrafoInteiro() {
        val indice = currentIndex
        val paragrafo = paragraphs.getOrNull(indice)
        val texto = paragrafo?.texto
        if (texto == null) {
            registrarFimAntesDaPausa(null)
            onPlaybackCompleted()
            return
        }
        val pausaMs = PausasNaturais.aposParagrafo(
            texto,
            currentBaseSpeed * speedMultiplier,
            fator = appPrefs.estiloDeRitmo.fator,
            tipo = tipoEfetivoDe(paragrafo)
        )
        registrarFimAntesDaPausa(pausaMs)
        playJob = coroutineScope.launch {
            delay(pausaMs.toLong())
            aguardarRetomada()
            if (currentIndex == indice) onPlaybackCompleted()
        }
    }

    private fun onPlaybackCompleted() {
        fimDoParagrafoAnteriorNs = System.nanoTime()
        Log.d(TAG, "Playback completed for paragraph $currentIndex")
        if (segurarPelaSonecaDeCapitulo()) return
        avancarParagrafo(automatico = true)
    }

    /**
     * Soneca "fim do capítulo": o parágrafo que acabou de tocar é o último do capítulo (ou do livro). Pausa aqui,
     * na fronteira, e só ao retomar passa ao parágrafo seguinte. Assim o áudio para com o último parágrafo inteiro
     * e a pausa final já feita. Pausar depois de avançar (pelo serviço, de forma assíncrona) deixaria o início do
     * capítulo seguinte tocando, principalmente com o áudio já em cache. Sem fade: não há corte a suavizar, e um
     * fade dentro do último trecho abafaria as últimas palavras. Devolve true se segurou a leitura.
     */
    private fun segurarPelaSonecaDeCapitulo(): Boolean {
        val atual = paragraphs.getOrNull(currentIndex)?.indiceCapitulo
        val seguinte = paragraphs.getOrNull(currentIndex + 1)?.indiceCapitulo
        val dispara = sonecaDeCapituloDispara(
            SleepTimerManager.fimDoCapitulo.value, SleepTimerManager.armedToken, sessionToken, atual, seguinte
        ) && SleepTimerManager.dispararFimDoCapitulo(sessionToken)
        if (!dispara) return false
        pause()
        // Guarda pela geração, não pelo índice: setParagraphs pode remapear currentIndex enquanto a leitura está
        // segurada (texto bruto → limpo), e um índice guardado deixaria o avanço preso para sempre.
        val geracao = geracaoDeReproducao
        playJob = coroutineScope.launch {
            aguardarRetomada()
            if (geracaoDeReproducao == geracao) avancarParagrafo(automatico = true)
        }
        return true
    }

    fun release() {
        cancelarPreparo()
        preparo.soltarCancelamentoDoBridge()
        stop()
        // releaseAll() é trivial hoje; se ganhar trabalho real, precisa de ordem garantida (Mutex de processo).
        try { onnxEngine?.releaseAll() } catch (e: Exception) {
            Log.w(TAG, "Falha ao liberar o motor ONNX", e)
        }
        onnxEngine = null
        playerEngine?.release()
        playerEngine = null
        coroutineScope.cancel()
    }
}

/** Vista sem cópia usada apenas durante o remapeamento. */
private class TextosDosParagrafos(private val paragrafos: List<Paragrafo>) : AbstractList<String>() {
    override val size: Int get() = paragrafos.size
    override fun get(index: Int): String = paragrafos[index].texto
}

private fun tipoEfetivoDe(par: Paragrafo?): TipoParagrafo {
    par ?: return TipoParagrafo.CORPO
    return if (par.tipo != TipoParagrafo.CORPO) par.tipo else inferirTipoParagrafo(par.texto)
}
