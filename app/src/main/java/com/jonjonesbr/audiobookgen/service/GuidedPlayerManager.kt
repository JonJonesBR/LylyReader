package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.ReadingStartDetector
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.MigracaoDaPosicao
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class GuidedPlayerManager(
    private val context: Context,
    private val pythonUseCase: PythonEngineUseCase,
    // Escopo das coroutines do player. O padrão é o de produção (Main + SupervisorJob); testes podem
    // passar um escopo com TestDispatcher para controlar o tempo sem mudar o comportamento do app.
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
) {
    companion object {
        // Incrementa a cada instância — identifica de forma única cada sessão de leitura
        // guiada (um novo livro ou uma reinicialização do manager gera um token novo), para
        // observadores assíncronos (SleepTimerManager, GuidedReadingService) distinguirem
        // eventos de uma sessão já substituída dos da sessão vigente.
        private val tokenGenerator = java.util.concurrent.atomic.AtomicLong(0)
    }

    /** Identifica esta instância/sessão de forma única — ver uso em [GuidedPlaybackBridge]. */
    val sessionToken: Long = tokenGenerator.incrementAndGet()

    private val appPrefs = AppPrefs(context)
    private val diagnostico: DiagnosticoDaGuiada = DiagnosticoDaGuiada(
        context,
        appPrefs,
        DiagnosticoDaGuiada.Callbacks(
            indiceAtual = { currentIndex },
            geracaoAtual = { geracaoDeReproducao },
            comandosAtuais = { comandosDeReproducao },
            vozEMotorAtual = { vozEMotorAtuais() },
            velocidadeAtual = { speedMultiplier },
            paragrafosAtuais = { paragraphs },
            ajustesDeAudio = { ajustesDeAudio() }
        )
    )

    private val perfil: PerfilDaLeituraGuiada = PerfilDaLeituraGuiada(
        context,
        appPrefs,
        PerfilDaLeituraGuiada.Callbacks(
            cancelarPreparo = { cancelarPreparo() },
            aplicarVelocidadeAoVivo = { mult ->
                diagnostico.invalidar()
                player.aplicarVelocidade(currentBaseSpeed * mult)
                velocidadeDoTrechoMudou()
            },
            aplicarTimbreNoPlayer = { timbre -> player.aplicarTimbreNoMotor(timbre) }
        )
    )

    // Progresso de texto e modo oração do parágrafo em leitura (ver SequenciaDeTrechos).
    private val sequencia: SequenciaDeTrechos = SequenciaDeTrechos()

    // Motor do trecho, barra da sessão e troca de motor (ver PlayerDaGuiada).
    private val player: PlayerDaGuiada = PlayerDaGuiada(
        context,
        appPrefs,
        diagnostico,
        sequencia,
        PlayerDaGuiada.Callbacks(
            aplicarTimbre = { perfil.aplicarTimbre() },
            indiceAtual = { currentIndex },
            sessaoVigente = { GuidedPlaybackBridge.manager === this@GuidedPlayerManager },
            aoFalharTrecho = {
                sequencia.soltarPalavras()
                progresso.parar()
            },
            erroDoTrecho = {
                _state.update {
                    it.copy(
                        isPlaying = false, isLoading = false, progressPct = 0f,
                        palavraAtual = null,
                        error = context.getString(R.string.erro_guiada_trecho_nao_tocou)
                    )
                }
                sequencia.liberarEsperaNoErro()
            },
            trechoTerminou = {
                diagnostico.trechoTerminou()
                sequencia.soltarPalavras()
                _state.update { if (it.palavraAtual != null) it.copy(palavraAtual = null) else it }
            },
            fimDoAudio = {
                if (!(sequencia.modoOracoes && sequencia.concluirOracao())) avanco.aoTerminarParagrafoInteiro()
            }
        )
    )

    // Barra de progresso do tique de leitura (ver ProgressoDaGuiada).
    private val progresso: ProgressoDaGuiada = ProgressoDaGuiada(
        context,
        coroutineScope,
        appPrefs,
        sequencia,
        ProgressoDaGuiada.Callbacks(
            motorAtual = { player.motor },
            atualizarEstado = { transformacao -> _state.update(transformacao) }
        )
    )

    // Soneca da leitura guiada: início para retomar e pausa do fim de capítulo (ver SonecaNaGuiada).
    private val soneca: SonecaNaGuiada = SonecaNaGuiada(
        appPrefs,
        sessionToken,
        SonecaNaGuiada.Callbacks(
            caminhoArquivo = { caminhoArquivo },
            paragrafos = { paragraphs },
            indiceAtual = { currentIndex },
            geracaoAtual = { geracaoDeReproducao },
            pausar = { pause() },
            aguardarRetomada = { aguardarRetomada() },
            avancar = { avanco.avancarAutomatico() },
            lancarEspera = { bloco -> playJob = coroutineScope.launch { bloco() } }
        )
    )

    // Avanço da leitura: próximo parágrafo, fim de parágrafo com pausa natural, fim de livro e soneca de capítulo.
    private val avanco: AvancoDaGuiada = AvancoDaGuiada(
        context, appPrefs, diagnostico, soneca,
        AvancoDaGuiada.Callbacks(
            paragrafos = { paragraphs },
            indiceAtual = { currentIndex },
            velocidadeBase = { currentBaseSpeed },
            multiplicadorVelocidade = { speedMultiplier },
            aguardarRetomada = { aguardarRetomada() },
            lancarEspera = { bloco -> playJob = coroutineScope.launch { bloco() } },
            trocandoDeLivro = { trocandoDeLivro },
            haProximoDaFila = { filaSequencia.isNotEmpty() },
            iniciarParagrafo = { indice, automatico -> iniciarParagrafo(indice, automatico) },
            iniciarTrocaDeLivro = { fila.iniciarTroca() },
            pararComoConcluido = { stop(livroConcluido = true) },
            caminhoArquivo = { caminhoArquivo }
        )
    )

    private var paragraphs: List<Paragrafo> = emptyList()
    internal val paragrafosDaNarracao: List<Paragrafo> get() = paragraphs

    private var currentIndex = -1
    // Texto do parágrafo que play() começou a ler, na lista daquele momento. Ao reabrir o leitor o texto chega duas
    // vezes (bruto, depois limpo) e cada troca remapeia o índice: sem esta âncora o segundo remapeamento partia do
    // primeiro, que podia ter caído no parágrafo vizinho, e o marcador ficava um à frente do áudio.
    private var textoAncora: String? = null
    private val speedMultiplier: Float get() = perfil.speedMultiplier
    private var currentBaseSpeed: Float = 1.0f

    val playbackSpeedMultiplier: Float get() = speedMultiplier

    /** Ajusta a velocidade de reprodução ao vivo (aplica já no parágrafo atual). */
    fun setSpeedMultiplier(mult: Float) {
        perfil.definirVelocidade(mult, caminhoArquivo)
    }

    /** A velocidade mudou ao vivo: a barra da sessão só anda na velocidade nova a partir de agora (rb-41). */
    private fun velocidadeDoTrechoMudou() {
        // Mesma conta do setPlaybackSpeed acima (sem o fator de fala, como o motor já faz).
        player.registrarVelocidade(currentBaseSpeed * speedMultiplier)
    }

    /** Registra a voz escolhida pelo usuário para o livro em leitura (perfil por documento). */
    fun registrarVozEscolhida(vozId: String, motor: String) {
        diagnostico.invalidar()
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
        diagnostico.conferirConfig()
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
            if (field != value) diagnostico.reiniciar()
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

    // Trecho do player para a barra da notificação (rb-41): o StateFlow vem do PlayerDaGuiada.
    // Não vai no GuidedState: esse emite a cada tique e a sessão só precisa saber quando o trecho começa,
    // para, troca de velocidade ou termina.
    internal val trechoNaSessao: StateFlow<TrechoNaSessao?> = player.trechoNaSessao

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
            entrarModoOracoes = { chars -> sequencia.entrar(chars) },
            sairModoOracoes = { minhaGeracao ->
                sequencia.sair(minhaGeracao, geracaoDeReproducao, limparPalavras = true)
            },
            partesParaTomDasFalas = { perfil.partesParaTomDasFalas(it) },
            aoIniciarPrimeiraParte = { speedVal ->
                comecouATocar(speedVal)
                diagnostico.inicioDeParagrafo("inicio_rapido", "direta")
            },
            pausaEntrePartes = { textoParte, textoParagrafo, speedVal ->
                avanco.pausaDepoisDe(textoParte, textoParagrafo, false, speedVal)
            },
            pararProgressoEmErro = {
                progresso.parar()
                player.publicarTrecho(tocando = false)
            },
            prefetchProximo = { prefetchParagrafos.agendar(currentIndex + 1) },
            textoFinalDoParagrafo = { padrao -> paragraphs.getOrNull(currentIndex)?.texto ?: padrao },
            velocidadeEfetiva = { currentBaseSpeed * speedMultiplier },
            aguardarRetomada = { aguardarRetomada() },
            aoPlanejarPausaFinal = { diagnostico.fimAntesDaPausa(it) },
            aoConcluirParagrafo = { minhaGeracao ->
                if (geracaoDeReproducao == minhaGeracao) avanco.onPlaybackCompleted()
            },
            reproduzirParte = { trecho, aoIniciar ->
                sequencia.apontarTrecho(trecho.parte.charsAcumulados, trecho.parte.texto.length, trecho.palavras)
                aguardarRetomada()
                sequencia.criarEspera()
                val fatorFala = perfil.fatorDaFala(
                    trecho.perfilVozPersonagem,
                    trecho.partesDasFalas,
                    trecho.parte.charsAcumulados,
                    trecho.parte.texto.length,
                    sequencia.charsDoParagrafo
                )
                player.tocarEAguardarFim(
                    trecho.arquivo, trecho.speedVal * speedMultiplier * fatorFala, trecho.parte.texto, aoIniciar
                )
            },
            publicarErro = { indice, mensagem -> mostrarErro(indice, mensagem) }
        )
    )

    private val reproducaoPorFalantes: ReproducaoPorFalantes = ReproducaoPorFalantes(
        context,
        coroutineScope,
        ReproducaoPorFalantes.Callbacks(
            geracaoAtual = { geracaoDeReproducao },
            entrarModoOracoes = { chars -> sequencia.entrar(chars) },
            sairModoOracoes = { minhaGeracao ->
                sequencia.sair(minhaGeracao, geracaoDeReproducao, limparPalavras = false)
            },
            criarSintetizador = { motor -> sintetizadorPara(motor) },
            reproduzirSegmento = { segmento, aoIniciar ->
                sequencia.apontarTrecho(segmento.inicio, segmento.tamanho)
                aguardarRetomada()
                sequencia.criarEspera()
                val fatorPersonagem = perfil.aplicarTimbreDoPersonagem(segmento.perfilVoz)
                player.tocarEAguardarFim(
                    segmento.arquivo, segmento.speedVal * speedMultiplier * fatorPersonagem, null, aoIniciar
                )
            },
            aoIniciarPrimeiroSegmento = { speedVal ->
                diagnostico.transicaoDeParagrafo("direta")
                comecouATocar(speedVal)
            },
            pausaDepoisDoSegmento = { textoSegmento, textoParagrafo, ultimo, speedVal ->
                avanco.pausaDepoisDe(textoSegmento, textoParagrafo, ultimo, speedVal)
            },
            aoPlanejarPausaFinal = { diagnostico.fimAntesDaPausa(it) },
            publicarErro = { mensagem -> mostrarErro(currentIndex, mensagem) },
            aoConcluirParagrafo = { avanco.onPlaybackCompleted() },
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
            entrarModoOracoes = { chars -> sequencia.entrar(chars) },
            sairModoOracoes = { minhaGeracao ->
                sequencia.sair(minhaGeracao, geracaoDeReproducao, limparPalavras = true)
            },
            partesParaTomDasFalas = { perfil.partesParaTomDasFalas(it) },
            agendarProximoParagrafo = { _, ritmo, _ ->
                agendarProximoComNarrador(ritmo)
            },
            reproduzirUnidade = { unidade, aoIniciar ->
                val (_, motorAtual) = vozEMotorAtuais()
                sequencia.apontarTrecho(
                    unidade.oracao.charsAcumulados,
                    unidade.oracao.texto.length,
                    carregarPalavrasEdge(
                        motorAtual, unidade.arquivo, unidade.oracao.texto, unidade.oracao.charsAcumulados
                    )
                )
                aguardarRetomada()
                sequencia.criarEspera()
                val fatorFala = perfil.fatorDaFala(
                    unidade.perfilVozPersonagem,
                    unidade.partesDasFalas,
                    unidade.oracao.charsAcumulados,
                    unidade.oracao.texto.length,
                    unidade.totalDasOracoes
                )
                val comandosAntes = comandosDeReproducao
                // Só o multiplicador muda ao vivo (ação do usuário); speedVal é fixo dentro do parágrafo.
                // Não usar currentBaseSpeed aqui: ele é trocado logo abaixo, no 1º trecho do parágrafo.
                val multiplicadorAntes = speedMultiplier
                val inicioTocarNs = System.nanoTime()
                // A velocidade com que o trecho começou: uma mudança ao vivo durante o trecho não vale para ele.
                val velocidadeAplicada = unidade.speedVal * speedMultiplier * fatorFala
                val tocou = player.tocarEAguardarFim(
                    unidade.arquivo, velocidadeAplicada, unidade.oracao.texto, aoIniciar
                )
                if (!tocou) {
                    null
                } else {
                    val tocouMs = (System.nanoTime() - inicioTocarNs) / DiagnosticoDaGuiada.NS_POR_MS_DIAGNOSTICO
                    // Se o usuário pausou, mexeu na velocidade ou trocou o trecho no meio, a medida não vale.
                    val medicaoValida = comandosDeReproducao == comandosAntes &&
                        speedMultiplier == multiplicadorAntes
                    ResultadoDaUnidade(velocidadeAplicada, tocouMs, medicaoValida)
                }
            },
            aoIniciarPrimeiraOracao = { speedVal, origemDoAudio ->
                comecouATocar(speedVal)
                diagnostico.inicioDeParagrafo("oracoes", origemDoAudio)
            },
            pausaDepoisDe = { textoTrecho, textoParagrafo, ultimo, speedVal ->
                avanco.pausaDepoisDe(textoTrecho, textoParagrafo, ultimo, speedVal)
            },
            aoPlanejarPausaFinal = { diagnostico.fimAntesDaPausa(it) },
            motorPlayerEmUso = { player.motorEmUso() },
            aguardarRetomada = { aguardarRetomada() },
            publicarErro = { mensagem -> mostrarErro(currentIndex, mensagem) },
            aoConcluirParagrafo = { avanco.onPlaybackCompleted() }
        )
    )

    // Parágrafo tocado como unidade única (ver ReproducaoDeParagrafoInteiro).
    private val reproducaoDeParagrafoInteiro: ReproducaoDeParagrafoInteiro = ReproducaoDeParagrafoInteiro(
        context,
        diagnostico,
        ReproducaoDeParagrafoInteiro.Callbacks(
            multiplicadorVelocidade = { speedMultiplier },
            buscarPrefetch = { indice, voz, ritmo, textHash ->
                prefetchParagrafos.buscar(indice, voz, ritmo, textHash)?.path
            },
            inicioRapido = { pedido -> inicioRapidoEdge.tocar(pedido) },
            criarSintetizador = { motor -> sintetizadorPara(motor) },
            fatorDoPersonagem = { perfilVoz -> perfil.aplicarTimbreDoPersonagem(perfilVoz) },
            fatorDoTexto = { texto ->
                perfil.aplicarTimbreDoTrecho(perfil.partesParaTomDasFalas(texto), 0, texto.length, texto.length)
            },
            definirVelocidadeBase = { speedVal -> currentBaseSpeed = speedVal },
            definirPalavras = { palavras -> sequencia.definirPalavras(palavras) },
            aguardarRetomada = { aguardarRetomada() },
            tocarTrecho = { arquivo, velocidade, texto ->
                player.trechoFalhou = false
                player.tocarTrecho(arquivo, velocidade, texto)
            },
            trechoFalhou = { player.trechoFalhou },
            marcarTocando = {
                _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
                progresso.iniciar()
            },
            agendarProximoComNarrador = { ritmo -> agendarProximoComNarrador(ritmo) },
            estadoDeErro = { indice, mensagem -> estadoDeErro(indice, mensagem) }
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

    private var playJob: Job? = null

    // Sintetizadores da leitura e o cache do motor ONNX (ver SintetizadoresDaGuiada).
    private val sintetizadores: SintetizadoresDaGuiada = SintetizadoresDaGuiada(context, pythonUseCase) {
        caminhoArquivo
    }

    /** Sintetizador do motor pedido, com o caminho e o cache ONNX deste livro. */
    private fun sintetizadorPara(motor: String): TtsSynthesizer = sintetizadores.sintetizadorPara(motor)

    /** Começou a tocar um trecho do parágrafo: velocidade base, estado "tocando" e o tique de progresso. */
    private fun comecouATocar(speedVal: Float) {
        currentBaseSpeed = speedVal
        _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) }
        progresso.iniciar()
    }

    /** Erro do parágrafo: invalida o diagnóstico e mostra a mensagem. */
    private fun mostrarErro(indice: Int, mensagem: String) {
        diagnostico.invalidar()
        estadoDeErro(indice, mensagem)
    }

    /** Mostra a mensagem de erro no estado da leitura (sem mexer no diagnóstico). */
    private fun estadoDeErro(indice: Int, mensagem: String) {
        _state.update { GuidedState(indice, isPlaying = false, isLoading = false, error = mensagem) }
    }

    private val prefetchParagrafos: PrefetchDeParagrafos = PrefetchDeParagrafos(
        coroutineScope,
        PrefetchDeParagrafos.Callbacks(
            paragrafos = { paragraphs },
            vozEMotorAtuais = { vozEMotorAtuais() },
            ritmoAtual = { appPrefs.ritmo },
            usaPipelineDeOracoes = { motor -> usaPipelineDeOracoes(motor) },
            criarSintetizador = { motor -> sintetizadorPara(motor) },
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
    // serve pra narração contínua por frase, com as pausas naturais (ver AvancoDaGuiada.pausaDepoisDe),
    // em vez de blocos de parágrafo inteiro — pedido explícito do usuário.
    // O estado/UI (índice, destaque, "N de M") continuam por PARÁGRAFO; o callback de
    // fim de áudio é roteado para o loop de orações enquanto uma sequência está ativa.
    private val pausaDaLeitura = PausaDaLeitura()
    // Identifica a reprodução corrente. play() incrementa; a limpeza no `finally` de uma
    // reprodução CANCELADA (que só roda quando a síntese em andamento devolve o controle, às vezes
    // segundos depois) não pode apagar o estado da reprodução nova — era o que fazia o destaque
    // correr até o fim do parágrafo e as orações seguintes perderem o prefetch ao trocar de voz.
    private var geracaoDeReproducao = 0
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

    // Parágrafo em leitura: separador, falantes, orações ou unidade única (ver LeituraDoParagrafo). Recebe as
    // partes já declaradas acima; o playJob de play() só chama tocar().
    private val leituraDoParagrafo: LeituraDoParagrafo = LeituraDoParagrafo(
        context,
        appPrefs,
        diagnostico,
        sequencia,
        prefetchParagrafos,
        antecipacao,
        reproducaoPorFalantes,
        reproducaoPorOracoes,
        reproducaoDeParagrafoInteiro,
        LeituraDoParagrafo.Callbacks(
            paragrafos = { paragraphs },
            indiceAtual = { currentIndex },
            vozEMotorAtuais = { vozEMotorAtuais() },
            multiplicadorVelocidade = { speedMultiplier },
            sintetizadorPara = { motor -> sintetizadorPara(motor) },
            agendarProximoComNarrador = { ritmo -> agendarProximoComNarrador(ritmo) },
            aguardarRetomada = { aguardarRetomada() },
            aoConcluirParagrafo = { avanco.onPlaybackCompleted() },
            estadoTocando = { _state.update { GuidedState(currentIndex, isPlaying = true, isLoading = false) } },
            estadoDeErro = { indice, mensagem -> estadoDeErro(indice, mensagem) }
        )
    )

    // Caches de áudio pré-sintetizado: liberação sob pressão e preparação dos testes (ver CachesDaGuiada).
    private val caches: CachesDaGuiada = CachesDaGuiada(prefetchParagrafos, antecipacao, reproducaoPorOracoes, _state)

    // Preparo do capítulo (pré-renderização) e as unidades dele (ver PreparoDaGuiada).
    private val preparoDaGuiada: PreparoDaGuiada = PreparoDaGuiada(
        context,
        coroutineScope,
        appPrefs,
        reproducaoPorFalantes,
        PreparoDaGuiada.Callbacks(
            paragrafos = { paragraphs },
            vozEMotorAtuais = { vozEMotorAtuais() },
            estadoDaLeitura = { _state.value },
            leituraPausada = { estaPausado },
            leituraSintetizando = { leituraSintetizando() },
            criarSintetizador = { motor -> sintetizadorPara(motor) },
            liberarGerenciador = { release() }
        )
    )

    // Assume a sessão da bridge e do serviço quando um parágrafo começa (ver SessaoDaGuiada).
    private val sessao: SessaoDaGuiada = SessaoDaGuiada(
        context,
        sessionToken,
        SessaoDaGuiada.Callbacks(
            sessaoNova = { GuidedPlaybackBridge.manager !== this@GuidedPlayerManager },
            liberarManagerAnterior = {
                GuidedPlaybackBridge.manager?.takeIf { it !== this@GuidedPlayerManager }?.release()
            },
            ativarNaBridge = { GuidedPlaybackBridge.activate(this@GuidedPlayerManager, trackName, caminhoArquivo) }
        )
    )

    init {
        player.iniciarMotor()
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
                if (GuidedPlaybackBridge.manager === this@GuidedPlayerManager) player.aplicarFadeDaSoneca(fator)
            }
        }
    }

    /** Aplica já o timbre salvo nas preferências ao áudio em reprodução (diálogo de timbre). */
    fun aplicarTimbre() {
        perfil.aplicarTimbre()
    }

    /** Dispara o pré-aquecimento do Kokoro (ver [preAquecerKokoro]) com a voz/motor vigentes no momento do launch. */
    private fun preAquecerKokoroSeConfigurado() {
        coroutineScope.launch {
            val (voz, motor) = vozEMotorAtuais()
            preAquecerKokoro(context, voz, motor)
        }
    }

    fun guardarInicioSoneca(visivel: Int? = null) {
        soneca.guardarInicio(visivel)
    }

    fun inicioSoneca(): Int? = soneca.inicio()

    fun setParagraphs(newParagraphs: List<Paragrafo>, capitulos: List<Capitulo> = emptyList()) {
        diagnostico.atualizarCapitulos(newParagraphs, capitulos)
        // Idempotente: se o conteúdo é o mesmo (ex.: reconexão ao reabrir o leitor), apenas
        // atualiza as referências sem limpar o prefetch já em andamento nem o índice atual.
        val mesmoConteudo = mesmoTexto(paragraphs, newParagraphs)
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
            progresso.zerarContadorDeEscuta()
            com.jonjonesbr.audiobookgen.tts.VocabularioDoLivro.registrar(
                context, "leitura", newParagraphs
            )
        }
        this.paragraphs = newParagraphs
    }

    fun setSpeakerAttribution(result: SpeakerAttributionResult?) {
        diagnostico.invalidar()
        reproducaoPorFalantes.definirAtribuicao(result)
        if (caminhoArquivo.isNotBlank()) {
            reproducaoPorFalantes.vozesAtivas = appPrefs.vozesPersonagensAtivas(caminhoArquivo)
        }
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
    }

    /** Alterna em tempo real entre vozes dos personagens e só narrador, preservando o elenco salvo. */
    fun definirVozesDePersonagensAtivas(ativo: Boolean) {
        diagnostico.invalidar()
        reproducaoPorFalantes.vozesAtivas = ativo
        antecipacao.limpar()
        prefetchParagrafos.cancelarELimpar()
        cancelarPreparo()
    }

    private fun agendarProximoComNarrador(ritmo: Int) {
        val (vozNarrador, motorNarrador) = vozEMotorAtuais()
        val motorEfetivoNarrador = VoiceCatalog.effectiveEngine(vozNarrador, motorNarrador)
        if (usaPipelineDeOracoes(motorEfetivoNarrador)) {
            val synthesizerNarrador = sintetizadorPara(motorEfetivoNarrador)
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
        player.trechoFalhou = false
        geracaoDeReproducao++
        diagnostico.preparar(automatico, saltoDeCapitulo)
        // Zera já o estado da sequência anterior: a nova assume o controle agora.
        sequencia.zerar()
        _state.update { GuidedState(index, isPlaying = false, isLoading = true) }

        sessao.assumir()

        // Re-initialize engine in case of engine preferences change
        player.iniciarMotor()

        // O avanço automático pode aproveitar o Edge ainda em andamento. Saltos nunca esperam.
        if (!automatico) prefetchParagrafos.cancelar()
        reproducaoPorOracoes.cancelarPendentes()
        // Prioridade absoluta ao salto manual do usuário: encerra imediatamente antecipações de outros índices.
        if (!automatico) {
            antecipacao.cancelarExceto(index)
        }

        playJob = coroutineScope.launch {
            leituraDoParagrafo.tocar(index, automatico, inicioFrase)
        }
    }

    /** Libera áudios pré-sintetizados em memória sob pressão do sistema (ver CachesDaGuiada). */
    fun soltarCacheEmMemoria() {
        caches.soltarCacheEmMemoria()
    }

    internal fun popularCacheParaTeste(
        indicesPrefetch: List<Int>,
        indiceAtivo: Int = -1,
        tocando: Boolean = false
    ) {
        caches.popularParaTeste(indicesPrefetch, indiceAtivo, tocando)
    }

    internal fun indicesEmCacheParaTeste(): Set<Int> = caches.indicesParaTeste()

    internal fun temOracoesEmCacheParaTeste(): Boolean = caches.temOracoesParaTeste()

    internal fun modoOracoesParaTeste(): Boolean = sequencia.modoOracoes

    /** Pausado pelo usuário, pela soneca, pelo fone ou pelo foco de áudio (o laço está segurado). */
    val estaPausado: Boolean get() = pausaDaLeitura.ativa

    /**
     * Progresso (0 a 1) do parágrafo que está sendo narrado. Com a guiada pausada, o estado já voltou a 0
     * (progresso.parar), então devolve o valor guardado na pausa.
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
        diagnostico.invalidar()
        // A pausa guarda o progresso: com a tela apagada o último tick pode ter 500 ms de atraso. Lê o player agora.
        // Depois de um erro do player, não: o motor não pode mais ser lido.
        if (!player.trechoFalhou && player.estaTocando()) progresso.atualizar()
        val iniciou = pausaDaLeitura.pausar(_state.value.progressPct) {
            !player.trechoFalhou && player.estaTocando()
        }
        if (!iniciou) return
        palavraNaPausa = _state.value.palavraAtual?.first
        progresso.parar()
        player.pausar()
        player.publicarTrecho(tocando = false)
        _state.update { it.copy(isPlaying = false, error = null) }
    }

    fun resume() {
        comandosDeReproducao++
        diagnostico.invalidar()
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
        if (player.trechoFalhou && currentIndex in paragraphs.indices) {
            play(currentIndex)
            return
        }
        if (currentIndex >= 0 && currentIndex < paragraphs.size) {
            palavraNaPausa = null
            val retomarPlayer = pausaDaLeitura.retomarPlayer()
            if (retomarPlayer) player.retomar()
            player.publicarTrecho(tocando = retomarPlayer)
            AudioPlayerService.fecharSeAberto()
            _state.update { it.copy(isPlaying = true, error = null) }
            progresso.iniciar()
        }
    }

    /** Segura o laço de reprodução enquanto o usuário mantém a pausa (não inicia a próxima unidade). */
    private suspend fun aguardarRetomada() {
        pausaDaLeitura.aguardarRetomada()
    }

    /** Para o áudio e os laços de síntese, sem mexer na sessão (bridge, estado, serviço). */
    private fun interromperAudio() {
        diagnostico.reiniciar()
        playJob?.cancel()
        pausaDaLeitura.limpar()
        progresso.parar()
        prefetchParagrafos.cancelar()
        reproducaoPorOracoes.cancelarPendentes()
        antecipacao.limpar()
        sequencia.zerar()
        player.publicarTrecho(tocando = false)
        player.parar()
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
        player.limparTrecho()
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
        avanco.next()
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
    // (motor lento), só anda com a leitura parada, para não atrasar a fala. Ver PreparoDaGuiada.

    /** A tela que iniciou o preparo já foi fechada: libera este gerenciador quando o preparo terminar. */
    var liberarAoFimDoPreparo: Boolean
        get() = preparoDaGuiada.liberarAoFim
        set(valor) { preparoDaGuiada.liberarAoFim = valor }

    /** Quantas unidades o preparo de [desde]..[ate] sintetizaria (para estimar e confirmar com o usuário). */
    fun contarUnidadesParaPreparo(desde: Int, ate: Int): Int = preparoDaGuiada.contarUnidades(desde, ate)

    /** Motor lento: o preparo só anda com a leitura parada. Só para a nota da confirmação (rb-25). */
    fun preparoEsperaALeitura(): Boolean = preparoDaGuiada.esperaALeitura()

    /** Leitura ao vivo sintetizando agora (carregando, orações pendentes, handoff ou prefetch). Só na Main. */
    private fun leituraSintetizando(): Boolean {
        val estado = _state.value
        return estado.index >= 0 && (
            estado.isLoading || reproducaoPorOracoes.temPendentes() ||
                antecipacao.ativo() || prefetchParagrafos.ativo()
            )
    }

    fun preparandoCapitulo(): Boolean = preparoDaGuiada.ativo()

    fun cancelarPreparo() {
        preparoDaGuiada.cancelar()
    }

    /** Começa a preparar os parágrafos [desde]..[ate]. [titulo] aparece na notificação. */
    fun prepararCapitulo(desde: Int, ate: Int, titulo: String) {
        if (paragraphs.isEmpty()) return
        preparoDaGuiada.iniciar(desde, ate, titulo)
    }

    fun release() {
        cancelarPreparo()
        preparoDaGuiada.soltarCancelamentoDoBridge()
        stop()
        sintetizadores.liberar()
        player.liberar()
        coroutineScope.cancel()
    }
}
