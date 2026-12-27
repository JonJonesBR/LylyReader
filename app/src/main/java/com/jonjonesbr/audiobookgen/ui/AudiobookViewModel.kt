package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R

import com.jonjonesbr.audiobookgen.domain.ExportStatus
import com.jonjonesbr.audiobookgen.domain.AmostraVozUseCase
import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.service.ArquivoComPersonagens
import com.jonjonesbr.audiobookgen.service.ConversionNotificationManager
import com.jonjonesbr.audiobookgen.service.ParametrosConversao
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.domain.mensagemDaFalhaDeExportacao
import com.jonjonesbr.audiobookgen.domain.PlayAudioUseCase
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.PlayerNotificationManager
import com.jonjonesbr.audiobookgen.service.ConversionWorker
import com.jonjonesbr.audiobookgen.service.ControleDaConversao
import com.jonjonesbr.audiobookgen.service.FilaDeConversao
import com.jonjonesbr.audiobookgen.data.ConversaoPausadaStore
import com.jonjonesbr.audiobookgen.domain.DocumentExportUseCase
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Motivo pelo qual [AudiobookViewModel.retomarConversaoPausada] não pôde retomar. */
enum class RetomadaFalha { SEM_JOB, JA_HA_CONVERSAO, ARQUIVO_AUSENTE, FALHA_AO_INICIAR }

sealed class ConversionDoneEvent {
    data class Sucesso(
        val caminho: String,
        val duracao: String,
        val tamanhoMb: String,
        val exportStatus: ExportStatus?,
        val runToken: String? = null,
        /** Título legível do audiobook pronto (o do livro); null se o worker não o informou. */
        val titulo: String? = null
    ) : ConversionDoneEvent()
    data class Erro(val mensagem: String, val runToken: String? = null) : ConversionDoneEvent()
    data class Cancelada(val runToken: String? = null) : ConversionDoneEvent()
    /** Parada pelo app (pausa): não é erro nem conclusão. A UI de continuar/descartar é de outra tarefa. */
    data class Pausada(val runToken: String? = null) : ConversionDoneEvent()
}


data class AudiobookUiState(
        // Processamento
        val processando: Boolean = false,
        val progressoPct: Int = 0,
        val progressoRunToken: String? = null,
        /** Título do audiobook em geração, informado pelo worker (o do livro); null até o worker informar. */
        val progressoNome: String? = null,
        val statusMessage: String = "",
        val arquivoSelecionadoNome: String = "",
        val arquivoSelecionadoUri: Uri? = null,
        val pastaDestinoUri: Uri? = null,
        val ultimoAudioUri: Uri? = null,
        val exportStatus: ExportStatus? = null,
        val conversionDone: ConversionDoneEvent? = null,

        // Catálogos
        val estilos: List<Pair<String, String>> = emptyList(),

        // Player
        val playerVisible: Boolean = false,
        val isPlaying: Boolean = false,
        val playerCurrentPosition: Int = 0,
        val playerDuration: Int = 0,
        val playerTrackName: String = "",
        val playerSpeed: Float = 1.0f,

        // Preview
        val amostraGerando: Boolean = false
)

/**
 * Um item da fila que falha depois de iniciar o próximo termina como SUCCEEDED com [ConversionWorker.KEY_RESULT_ERRO]
 * (ver ConversionWorker.resultadoDeErro). Para a tela, isso é um erro como qualquer FAILED.
 */
private val WorkInfo.estadoEfetivo: WorkInfo.State
    get() = if (outputData.getBoolean(ConversionWorker.KEY_RESULT_ERRO, false)) WorkInfo.State.FAILED else state

private fun Application.estilosDeNarracao() = listOf(
    "padrao" to " " + getString(R.string.style_standard),
    "terror" to " " + getString(R.string.style_horror),
    "acao" to "⚡ " + getString(R.string.style_action),
    "scifi" to " " + getString(R.string.estilo_ficcao_cientifica),
    "drama" to " " + getString(R.string.style_drama),
    "comedia" to " " + getString(R.string.style_comedy)
)

class AudiobookViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        /** Pausa padrão entre blocos da conversão (ms) — default do AppPrefs.pausaMs. */
        private const val PAUSA_MS_PADRAO = 600
        /** Teto da espera da amostra de voz (rb-29): a linha da lista volta a ▶ mesmo que algo não baixe. */
        const val ESPERA_MAXIMA_DA_AMOSTRA_MS = 180_000L
    }

    private var pausaMsAtual: Int = PAUSA_MS_PADRAO
    private var observacaoJob: Job? = null

    private val _uiState = MutableStateFlow(AudiobookUiState())
    val uiState: StateFlow<AudiobookUiState> = _uiState.asStateFlow()

    /**
     * Sobe a cada [pararPreview] e é também o número do pedido (rb-29): quem acompanha uma amostra compara com o
     * pedido dele. Uma amostra ou pronúncia que ainda está sendo gerada quando isso acontece não toca depois,
     * por cima da leitura guiada (rb-24). Só na main thread: as leituras são síncronas (`.value`).
     */
    private val geracaoDaAmostra = MutableStateFlow(0)

    /**
     * Job da amostra ou pronúncia em geração. [pararPreview] o cancela, para a síntese cancelada não seguir
     * gastando cota nem gravando cache à toa (rb-24b). O contador [geracaoDaAmostra] continua protegendo o resultado.
     */
    private var jobDaAmostra: Job? = null

    /** Verdadeiro enquanto a amostra é gerada ou a prévia toca; a leitura guiada espera isso acabar (rb-24). */
    val previewEmCurso: Flow<Boolean>
        get() = combine(_uiState, playerUseCase.tocando) { ui, tocando -> ui.amostraGerando || tocando }
            .distinctUntilChanged()

    /** Versão síncrona de [previewEmCurso], lida no momento (a regra de retomar da guiada usa). */
    fun previewEmCursoAgora(): Boolean = _uiState.value.amostraGerando || playerUseCase.tocando.value

    private val estilos = application.estilosDeNarracao()

    // Precisam ser declaradas antes do init{} abaixo: viewModelScope.launch usa
    // Dispatchers.Main.immediate, que roda a coroutine de forma síncrona quando já
    // estamos na main thread (sempre o caso na construção do ViewModel) — se essas
    // propriedades viessem depois do init{}, o corpo da coroutine rodaria antes delas
    // serem atribuídas, causando NullPointerException (bug real, não hipotético: já
    // aconteceu em produção).
    private val documentRepository = DocumentRepository(application)
    private val exportUseCase = DocumentExportUseCase(application)
    private val playerUseCase = PlayAudioUseCase(application)
    private val pythonEngine = PythonEngineUseCase(application)
    private val amostraVoz = AmostraVozUseCase(application, pythonEngine)
    private val conversionNotif = ConversionNotificationManager(getApplication())

    init {
        _uiState.update { it.copy(estilos = estilos) }
        // Python NÃO é mais iniciado aqui de propósito — abrir a tela (MainActivity/
        // ReaderActivity, que instanciam este ViewModel) não deve custar o startup do
        // interpretador se o usuário só vai navegar/ler. Cada operação que realmente
        // precisa do Python (preview, conversão, extração de texto, capa) garante sua
        // própria inicialização via PythonEngineUseCase.inicializarMotorSeNecessario().
        viewModelScope.launch {
            PlayerStateHolder.state.collect { ps ->
                _uiState.update {
                    it.copy(
                        playerVisible = ps.isVisible,
                        isPlaying = ps.isPlaying,
                        playerCurrentPosition = ps.currentPosition,
                        playerDuration = ps.duration,
                        playerTrackName = ps.trackName,
                        playerSpeed = ps.speed
                    )
                }
            }
        }
        // Retoma observação se houver uma conversão em andamento (ex: app foi morto pelo sistema)
        viewModelScope.launch {
            WorkManager.getInstance(getApplication())
                .getWorkInfosForUniqueWorkFlow(ConversionWorker.WORK_NAME)
                .filterNotNull()
                .collect { workInfos ->
                    val info = workInfos.firstOrNull() ?: return@collect
                    if ((info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED)
                        && !_uiState.value.processando) {
                        setProcessando(true)
                        _uiState.update { it.copy(statusMessage = getApplication<Application>().getString(R.string.status_conversion_running)) }
                        observarTrabalho(info.id)
                    }
                }
        }
    }

    // ── Gerenciamento de Estado ───────────────────────────────────────────────

    fun processarArquivoSelecionado(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val metadados = documentRepository.extrairMetadadosArquivo(uri)
            _uiState.update {
                it.copy(
                        arquivoSelecionadoUri = metadados.uri,
                        arquivoSelecionadoNome = metadados.nome
                )
            }
        }
    }

    fun registrarPastaDestino(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val metadados = documentRepository.processarPastaSaf(uri)
            _uiState.update { it.copy(pastaDestinoUri = metadados.uri) }
        }
    }

    // ── Python Use Cases ──

    /** Sem [caminhoDoLivro], o dicionário de pronúncia enviado ao motor é só o global. */
    fun prepararConfiguracoesPython(motor: String, chaveEfetiva: String, pausaMs: Int, caminhoDoLivro: String? = null) {
        pausaMsAtual = pausaMs
        viewModelScope.launch { pythonEngine.sincronizarConfiguracoes(motor, chaveEfetiva, pausaMs, caminhoDoLivro = caminhoDoLivro) }
    }

    /**
     * Gera e toca a amostra. Devolve o número do pedido (para [acompanharAmostra]), ou nulo quando já há uma amostra
     * sendo gerada e este pedido não foi aceito (rb-29).
     */
    @Suppress("LongParameterList")
    fun gerarAmostra(
        voz: String, ritmo: Int, motor: String, chaveGemini: String, texto: String = "", comparar: Boolean = false
    ): Int? {
        if (_uiState.value.amostraGerando) return null
        _uiState.update { it.copy(amostraGerando = true, statusMessage = getApplication<Application>().getString(R.string.status_gerando_amostra)) }
        val geracao = geracaoDaAmostra.value

        jobDaAmostra = viewModelScope.launch {
            when (val resultado = amostraVoz.gerar(voz, ritmo, motor, chaveGemini, texto, comparar)) {
                is ResultadoAmostra.Pronta -> {
                    // Pedido cancelado por pararPreview (outra voz, outro ouvir): não toca nem mexe no "gerando".
                    if (geracao != geracaoDaAmostra.value) return@launch
                    // A prévia começa antes de soltar "gerando": não existe instante com os dois falsos (rb-24).
                    iniciarPreview(resultado.caminho)
                    _uiState.update {
                        it.copy(amostraGerando = false, statusMessage = " " + getApplication<Application>().getString(R.string.amostra_pronta))
                    }
                }
                is ResultadoAmostra.Falha -> {
                    if (geracao != geracaoDaAmostra.value) return@launch
                    _uiState.update { it.copy(amostraGerando = false, statusMessage = resultado.mensagem) }
                }
            }
        }
        return geracao
    }

    /**
     * Acompanha o pedido [pedido] até a amostra acabar, parar ou o teto [tetoMs] estourar (rb-29). A cada mudança
     * avisa [aoMudar] com a fase do pedido. A fase é recalculada do valor atual (não dos valores emitidos): assim um
     * aviso fora de ordem não troca a fase de outro pedido. Ao sair, avisa PARADA se ainda não avisou.
     */
    suspend fun acompanharAmostra(
        pedido: Int,
        aoMudar: (FaseDaAmostra) -> Unit,
        tetoMs: Long = ESPERA_MAXIMA_DA_AMOSTRA_MS,
    ) {
        var ultima = FaseDaAmostra.PARADA
        try {
            val terminou = withTimeoutOrNull(tetoMs) {
                combine(geracaoDaAmostra, _uiState, playerUseCase.tocando) { _, _, _ ->
                    faseDoPedido(
                        pedido,
                        geracaoDaAmostra.value,
                        _uiState.value.amostraGerando,
                        playerUseCase.tocando.value,
                    )
                }
                    .distinctUntilChanged()
                    .transformWhile { fase ->
                        emit(fase)
                        fase != FaseDaAmostra.PARADA
                    }
                    .collect {
                        ultima = it
                        aoMudar(it)
                    }
                true
            }
            // Estourou o teto (nulo) com o pedido ainda vigente: cancela a geração e para o player, para que o ▶
            // não prometa um áudio que nunca vai tocar por cima da leitura guiada.
            if (terminou == null && geracaoDaAmostra.value == pedido) pararPreview()
        } finally {
            if (ultima != FaseDaAmostra.PARADA) aoMudar(FaseDaAmostra.PARADA)
        }
    }

    /**
     * Monta os parâmetros de conversão (motor, voz, velocidade, pausa) a partir das preferências
     * salvas do usuário e dispara o processamento. Usado pela leitura guiada (ReaderActivity)
     * para converter um trecho/capítulo/livro sem que a Activity precise montar os parâmetros —
     * essa orquestração estava inline em ReaderActivity.iniciarDownloadBackground.
     */
    fun iniciarProcessamentoDeTexto(
        arquivoEntrada: String,
        nomeAudiobook: String,
        livroOrigemCaminho: String? = null,
        speakerMapPath: String? = null,
        /** Livro de onde vem o texto (inteiro ou um capítulo): sua voz, velocidade e tom valem na conversão. */
        caminhoDoLivro: String? = livroOrigemCaminho
    ): Boolean {
        // Antes de prepararConfiguracoesPython: não mexer nas configurações do Python com um job pausado guardado.
        if (conversaoPausadaBloqueia()) return false
        val context = getApplication<Application>()
        val ajustes = ajustesDoLivro(caminhoDoLivro)
        val appPrefs = com.jonjonesbr.audiobookgen.data.AppPrefs(context)
        val chave = com.jonjonesbr.audiobookgen.data.SecurePreferences.getGeminiKeys(context)
        val saidaInterna = java.io.File(context.filesDir, "$nomeAudiobook.mp3").absolutePath

        prepararConfiguracoesPython(ajustes.motor, chave, appPrefs.pausaMs, caminhoDoLivro)
        return iniciarProcessamento(
            ParametrosConversao(
                arquivoEntrada = arquivoEntrada,
                voz = ajustes.voz,
                velocidade = com.jonjonesbr.audiobookgen.util.TtsRate.fromRitmo(ajustes.ritmo),
                estilo = "padrao",
                caminhoSaidaInterna = saidaInterna,
                motor = ajustes.motor,
                livroOrigemCaminho = livroOrigemCaminho,
                speakerMapPath = speakerMapPath,
                tomMeiosTons = ajustes.tomMeiosTons,
                agudosDb = ajustes.agudosDb,
                livroDicionarioCaminho = caminhoDoLivro
            )
        )
    }

    /**
     * Converte o livro INTEIRO da biblioteca (tela do livro → Gerar audiobook, sem passar pela tela antiga de conversão).
     * O que foi escolhido no painel ([voz]/[motor]/[ritmo]) vale mais que o perfil do livro, que vale mais que os globais.
     */
    fun iniciarConversaoDoLivro(
        caminhoDoLivro: String,
        nomeAudiobook: String,
        voz: String? = null,
        motor: String? = null,
        ritmo: Int? = null,
        estilo: String = "padrao"
    ) = iniciarConversao(caminhoDoLivro, nomeAudiobook, caminhoDoLivro, true, estilo, voz, motor, ritmo)

    /**
     * Ponto único para iniciar uma conversão pela tela "Conversões": [arquivo] é o que será lido (o livro ou um trecho em texto),
     * [caminhoDoLivro] é o livro de onde vêm voz/velocidade/tom (e o vínculo do MP3 com o livro quando [livroInteiro]).
     */
    @Suppress("LongParameterList")
    fun iniciarConversao(
        arquivo: String,
        nomeAudiobook: String,
        caminhoDoLivro: String?,
        livroInteiro: Boolean,
        estilo: String = "padrao",
        voz: String? = null,
        motor: String? = null,
        ritmo: Int? = null,
        runToken: String? = null,
        speakerMapPath: String? = null,
        filaItemId: String? = null
    ) {
        // Antes de prepararConfiguracoesPython: a Activity também checa, mas o ViewModel não pode depender disso.
        if (conversaoPausadaBloqueia()) return
        val context = getApplication<Application>()
        val ajustes = ajustesDoLivro(caminhoDoLivro, voz, motor, ritmo)
        val appPrefs = com.jonjonesbr.audiobookgen.data.AppPrefs(context)
        val chave = com.jonjonesbr.audiobookgen.data.SecurePreferences.getGeminiKeys(context)
        val saidaInterna = java.io.File(context.filesDir, "$nomeAudiobook.mp3").absolutePath

        // Montagem e início da conversão; com [comMapa] (texto reconstruído do mapa de personagens), usa-o no lugar de [arquivo].
        fun iniciar(comMapa: Pair<String, String>?): Boolean {
            prepararConfiguracoesPython(ajustes.motor, chave, appPrefs.pausaMs, caminhoDoLivro)
            return iniciarProcessamento(
                ParametrosConversao(
                    arquivoEntrada = comMapa?.first ?: arquivo,
                    voz = ajustes.voz,
                    velocidade = com.jonjonesbr.audiobookgen.util.TtsRate.fromRitmo(ajustes.ritmo),
                    estilo = estilo,
                    caminhoSaidaInterna = saidaInterna,
                    motor = ajustes.motor,
                    runToken = runToken,
                    livroOrigemCaminho = if (livroInteiro) caminhoDoLivro else null,
                    speakerMapPath = comMapa?.second ?: speakerMapPath,
                    tomMeiosTons = ajustes.tomMeiosTons,
                    agudosDb = ajustes.agudosDb,
                    filaItemId = filaItemId,
                    livroDicionarioCaminho = caminhoDoLivro
                )
            )
        }

        // Livro inteiro com vozes de personagens: o texto do mapa (o mesmo que o leitor usa) é gravado fora da thread principal.
        val livroComMapa = if (speakerMapPath == null && livroInteiro && caminhoDoLivro != null && caminhoDoLivro == arquivo) {
            caminhoDoLivro
        } else {
            null
        }
        if (livroComMapa == null) {
            iniciar(null)
            return
        }
        // Marca "processando" já agora, para um segundo toque não disparar outra conversão enquanto o texto é preparado.
        _uiState.update { it.copy(processando = true) }
        viewModelScope.launch {
            val comMapa = withContext(Dispatchers.IO) { ArquivoComPersonagens.preparar(context, livroComMapa) }
            if (!iniciar(comMapa)) _uiState.update { it.copy(processando = false) }
        }
    }

    /** Ajustes da conversão de um livro: escolha na hora > perfil do livro (voz, velocidade, tom) > preferências globais. */
    fun ajustesDoLivro(
        caminhoDoLivro: String?,
        escolhaVoz: String? = null,
        escolhaMotor: String? = null,
        escolhaRitmo: Int? = null
    ): com.jonjonesbr.audiobookgen.domain.AjustesDaConversao =
        com.jonjonesbr.audiobookgen.service.AjustesDoLivro.resolver(
            getApplication<Application>(), caminhoDoLivro, escolhaVoz, escolhaMotor, escolhaRitmo
        )

    /** Há um job pausado guardado: nova conversão não pode começar (sobrescreveria o job pausado). */
    private fun conversaoPausadaBloqueia(): Boolean =
        !com.jonjonesbr.audiobookgen.domain.PausaRegras.podeIniciarNovaConversao(
            ConversaoPausadaStore.existe(getApplication<Application>())
        )

    fun podeTentarNovamente(): Boolean {
        val p = ParametrosConversao.carregarUltimo(getApplication())
        return p != null && !conversaoPausadaBloqueia() && java.io.File(p.arquivoEntrada).exists()
    }

    fun tentarNovamente(): Boolean {
        val p = ParametrosConversao.carregarUltimo(getApplication())
            ?.takeIf { java.io.File(it.arquivoEntrada).exists() }
            ?: return false
        val novoToken = java.util.UUID.randomUUID().toString()
        val filaIdOriginal = p.filaItemId
        return if (filaIdOriginal == null) {
            iniciarProcessamento(p.copy(runToken = novoToken))
        } else {
            viewModelScope.launch {
                val filaId = filaIdOriginal.takeIf {
                    com.jonjonesbr.audiobookgen.service.reabrirItemDaFilaParaRetry(
                        getApplication(),
                        it,
                        novoToken,
                    )
                }
                iniciarProcessamento(p.copy(runToken = novoToken, filaItemId = filaId))
            }
            true
        }
    }

    /** Devolve false, sem enfileirar nada, se há uma conversão pausada guardada. */
    fun iniciarProcessamento(params: ParametrosConversao): Boolean {
        if (conversaoPausadaBloqueia()) return false
        ParametrosConversao.salvarUltimo(getApplication(), params)
        // Cancela conversão em andamento: ExistingWorkPolicy.REPLACE abaixo, no enqueue.
        _uiState.update {
            it.copy(
                processando = true,
                progressoPct = 0,
                statusMessage = getApplication<Application>().getString(R.string.status_starting),
                conversionDone = null,
                progressoRunToken = params.runToken,
                progressoNome = null
            )
        }

        val inputData = params.toInputData(pausaMsAtual)

        val request = OneTimeWorkRequestBuilder<ConversionWorker>()
            .setInputData(inputData)
            .build()

        WorkManager.getInstance(getApplication())
            .enqueueUniqueWork(ConversionWorker.WORK_NAME, ExistingWorkPolicy.REPLACE, request)

        observarTrabalho(request.id)
        return true
    }

    /** Retomada em curso: trava síncrona (thread principal) contra duplo toque em Continuar. */
    @Volatile
    private var retomando = false

    /**
     * Retoma a conversão pausada guardada em [ConversaoPausadaStore], reenfileirando o `Data` exato salvo (mesmo hash de job).
     * Falha (chamando [aoFalhar] na thread principal) se não houver conversão pausada, se já houver uma conversão ativa,
     * se o arquivo de origem sumiu ou se o enfileiramento falhou (nesse caso o job continua guardado e pausado).
     * [aoAceitar] roda depois que o trabalho foi enfileirado e o job saiu do disco. Chamadas repetidas enquanto uma
     * retomada está em curso (duplo toque) são ignoradas.
     */
    @Suppress("LongMethod")
    fun retomarConversaoPausada(
        reiniciarJob: String = "continuar",
        aoFalhar: (RetomadaFalha) -> Unit = {},
        aoAceitar: () -> Unit = {}
    ) {
        if (retomando) return
        retomando = true
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val pausada = withContext(Dispatchers.IO) { ConversaoPausadaStore.carregar(app) }
                if (pausada == null) {
                    aoFalhar(RetomadaFalha.SEM_JOB)
                    return@launch
                }
                val ativa = withContext(Dispatchers.IO) {
                    runCatching {
                        WorkManager.getInstance(app).getWorkInfosForUniqueWork(ConversionWorker.WORK_NAME).get()
                    }.getOrDefault(emptyList())
                        .any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
                }
                if (ativa) {
                    aoFalhar(RetomadaFalha.JA_HA_CONVERSAO)
                    return@launch
                }
                val arquivo = pausada.data.getString(ConversionWorker.KEY_ARQUIVO)
                if (arquivo == null || !java.io.File(arquivo).isFile) {
                    aoFalhar(RetomadaFalha.ARQUIVO_AUSENTE)
                    return@launch
                }
                ControleDaConversao.limpar()
                pausada.filaItemId?.let { FilaDeConversao.aoIniciarExecucao(app, it, pausada.runToken) }
                _uiState.update {
                    it.copy(
                        processando = true,
                        progressoPct = pausada.pct,
                        statusMessage = app.getString(R.string.status_starting),
                        conversionDone = null,
                        progressoRunToken = pausada.runToken,
                        progressoNome = null
                    )
                }
                val request: androidx.work.OneTimeWorkRequest
                try {
                    val dados = androidx.work.Data.Builder().putAll(pausada.data)
                        .putString(ConversionWorker.KEY_REINICIAR_JOB, reiniciarJob).build()
                    request = OneTimeWorkRequestBuilder<ConversionWorker>().setInputData(dados).build()
                    WorkManager.getInstance(app)
                        .enqueueUniqueWork(ConversionWorker.WORK_NAME, ExistingWorkPolicy.REPLACE, request)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Não enfileirou: o item volta a PAUSADO e o job pausado continua guardado para tentar de novo.
                    pausada.filaItemId?.let { FilaDeConversao.aoPausarExecucao(app, it, pausada.runToken) }
                    _uiState.update { it.copy(processando = false) }
                    aoFalhar(RetomadaFalha.FALHA_AO_INICIAR)
                    return@launch
                }
                observarTrabalho(request.id)
                // Só depois de enfileirar: se algo falhar antes, o job pausado continua guardado.
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { ConversaoPausadaStore.limpar(app) }
                conversionNotif.cancelarPausada()
                aoAceitar()
            } finally {
                retomando = false
            }
        }
    }

    /**
     * Descarta a conversão pausada: apaga o job no Python (os blocos já gerados), o arquivo guardado, cancela a
     * notificação e, se ela veio da fila, remove o item PAUSADO da fila.
     */
    fun descartarConversaoPausada() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val pausada = withContext(Dispatchers.IO) { ConversaoPausadaStore.carregar(app) }
            pausada?.job?.let { job -> PythonEngineUseCase(app).descartarJob(job) }
            withContext(Dispatchers.IO) { ConversaoPausadaStore.limpar(app) }
            conversionNotif.cancelarPausada()
            pausada?.filaItemId?.let { FilaDeConversao.aoDescartarPausado(app, it) }
        }
    }

    /**
     * Passa a acompanhar a conversão que já está em andamento (ou na fila de espera), se houver: a fila avança sozinha no worker,
     * então a tela, ao abrir ou ao ver um item terminar, precisa "plugar" no próximo. Retorna depois de procurar.
     */
    fun acompanharTrabalhoAtual(runToken: String?) {
        viewModelScope.launch {
            val infos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    WorkManager.getInstance(getApplication()).getWorkInfosForUniqueWork(ConversionWorker.WORK_NAME).get()
                }.getOrDefault(emptyList())
            }
            val ativo = infos.firstOrNull { !it.state.isFinished } ?: return@launch
            _uiState.update {
                it.copy(
                    processando = true,
                    progressoPct = 0,
                    statusMessage = "",
                    conversionDone = null,
                    progressoRunToken = runToken,
                    progressoNome = null
                )
            }
            observarTrabalho(ativo.id)
        }
    }

    internal var trabalhoObservado: java.util.UUID? = null
        private set

    private fun observarTrabalho(workId: java.util.UUID) {
        trabalhoObservado = workId
        observacaoJob?.cancel()
        var handled = false
        observacaoJob = viewModelScope.launch {
            WorkManager.getInstance(getApplication())
                .getWorkInfoByIdFlow(workId)
                .filterNotNull()
                .collect { info ->
                    if (handled) return@collect
                    when (info.estadoEfetivo) {
                        WorkInfo.State.RUNNING -> {
                            val pct = info.progress.getInt(ConversionWorker.KEY_PROGRESS_PCT, 0)
                            val msg = info.progress.getString(ConversionWorker.KEY_PROGRESS_MSG) ?: ""
                            val token = info.progress.getString(ConversionWorker.KEY_RUN_TOKEN)
                            // O nome chega antes do primeiro progresso (só com ele, pct 0 e msg vazia).
                            val nome = info.progress.getString(ConversionWorker.KEY_PROGRESS_NOME)
                            if (!nome.isNullOrBlank()) _uiState.update { it.copy(progressoNome = nome) }
                            if (pct > 0 || msg.isNotBlank()) setProgresso(pct, msg, token)
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            handled = true
                            setProcessando(false)
                            if (info.outputData.getBoolean(ConversionWorker.KEY_RESULT_PAUSADA, false)) {
                                val token = info.outputData.getString(ConversionWorker.KEY_RUN_TOKEN)
                                    ?: _uiState.value.progressoRunToken
                                _uiState.update {
                                    it.copy(
                                        statusMessage  = getApplication<Application>().getString(R.string.status_conversion_paused),
                                        conversionDone = ConversionDoneEvent.Pausada(token)
                                    )
                                }
                            } else {
                                handleConversionSuccess(resultadoDeSucesso(info.outputData))
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            handled = true
                            setProcessando(false)
                            val msg = info.outputData.getString(ConversionWorker.KEY_ERROR_MSG) ?: getApplication<Application>().getString(R.string.erro_desconhecido)
                            val token = info.outputData.getString(ConversionWorker.KEY_RUN_TOKEN)
                                ?: _uiState.value.progressoRunToken
                            conversionNotif.cancelar()
                            _uiState.update {
                                it.copy(
                                    statusMessage  = getApplication<Application>().getString(R.string.status_conversion_error, msg),
                                    conversionDone = ConversionDoneEvent.Erro(msg, token)
                                )
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            handled = true
                            setProcessando(false)
                            conversionNotif.cancelar()
                            val token = info.outputData.getString(ConversionWorker.KEY_RUN_TOKEN)
                                ?: _uiState.value.progressoRunToken
                            _uiState.update {
                                it.copy(
                                    statusMessage  = getApplication<Application>().getString(R.string.status_conversion_canceled),
                                    conversionDone = ConversionDoneEvent.Cancelada(token)
                                )
                            }
                        }
                        else -> { /* ENQUEUED / BLOCKED - aguarda */ }
                    }
                }
        }
    }

    /** Agrupa o outputData de sucesso pra não estourar o limite de parâmetros do handler. */
    private data class ResultadoConversao(
        val caminho: String,
        val duracao: String,
        val tamanhoMb: String,
        val capitulosJson: String? = null,
        val livroOrigemCaminho: String? = null,
        val runToken: String? = null,
        /** O worker já finalizou (marcas, vínculo e cópia para a pasta de saída); aqui só se lê o resultado. */
        val finalizado: Boolean = false,
        val exportUri: String? = null,
        val exportPasta: String? = null,
        val exportErro: String? = null,
        val titulo: String? = null
    )

    private fun resultadoDeSucesso(outputData: androidx.work.Data): ResultadoConversao {
        val w = ConversionWorker
        return ResultadoConversao(
            caminho = outputData.getString(w.KEY_RESULT_CAMINHO) ?: "",
            duracao = outputData.getString(w.KEY_RESULT_DURACAO) ?: "",
            tamanhoMb = outputData.getString(w.KEY_RESULT_TAMANHO) ?: "",
            capitulosJson = outputData.getString(w.KEY_RESULT_CAPITULOS),
            livroOrigemCaminho = outputData.getString(w.KEY_RESULT_LIVRO_ORIGEM),
            runToken = outputData.getString(w.KEY_RUN_TOKEN),
            finalizado = outputData.getBoolean(w.KEY_RESULT_FINALIZADO, false),
            exportUri = outputData.getString(w.KEY_RESULT_EXPORT_URI),
            exportPasta = outputData.getString(w.KEY_RESULT_EXPORT_PASTA),
            exportErro = outputData.getString(w.KEY_RESULT_EXPORT_ERRO),
            titulo = outputData.getString(w.KEY_RESULT_TITULO)
        )
    }

    private suspend fun handleConversionSuccess(resultado: ResultadoConversao) {
        val status = if (resultado.finalizado) {
            // Feito pelo worker (independe de a tela continuar aberta).
            val uri = resultado.exportUri?.let { android.net.Uri.parse(it) }
            if (uri != null) {
                ExportStatus.Sucesso(com.jonjonesbr.audiobookgen.domain.ExportResult(uri, resultado.exportPasta.orEmpty()))
            } else {
                ExportStatus.Erro(resultado.exportErro ?: getApplication<Application>().getString(R.string.status_export_error))
            }
        } else {
            // Resultados antigos ainda trazem os capítulos; os novos já foram salvos pelo worker.
            resultado.capitulosJson?.let { json ->
                com.jonjonesbr.audiobookgen.service.ChapterMarksStore.salvarJson(
                    getApplication(), resultado.caminho, json
                )
            }
            if (resultado.livroOrigemCaminho != null) {
                com.jonjonesbr.audiobookgen.data.LinkedBookStore.vincular(
                    getApplication(), resultado.livroOrigemCaminho, resultado.caminho
                )
            }
            exportUseCase.exportar(java.io.File(resultado.caminho), _uiState.value.pastaDestinoUri).fold(
                onSuccess = { exportado ->
                    // A Biblioteca lista a cópia exportada; o registro liga o arquivo interno a ela (P2).
                    // Falha aqui não pode derrubar uma exportação que já foi feita (P2).
                    runCatching {
                        com.jonjonesbr.audiobookgen.data.CopiaExportadaStore.gravar(
                            getApplication(), resultado.caminho, exportado.destUri.toString()
                        )
                    }.onFailure { Log.w("AudiobookViewModel", "Falha ao registrar a cópia exportada", it) }
                    ExportStatus.Sucesso(exportado)
                },
                onFailure = {
                    Log.w("AudiobookViewModel", "Falha ao exportar audiolivro", it)
                    ExportStatus.Erro(mensagemDaFalhaDeExportacao(getApplication(), it))
                }
            )
        }
        // ConversionWorker já mostra a notificação de conclusão (com o caminho/nome corretos
        // pro botão de tocar) assim que doWork() termina — chamar de novo aqui, ao observar o
        // MESMO sucesso via Flow, era um repost duplicado e concorrente: se o usuário tocasse
        // na notificação bem nesse intervalo, ela podia "reaparecer" logo após ser dispensada.
        _uiState.update {
            it.copy(
                exportStatus   = status,
                statusMessage  = getApplication<Application>().getString(R.string.status_concluido),
                progressoPct   = 100,
                conversionDone = ConversionDoneEvent.Sucesso(
                    caminho    = resultado.caminho,
                    duracao    = resultado.duracao,
                    tamanhoMb  = resultado.tamanhoMb,
                    exportStatus = status,
                    runToken = resultado.runToken,
                    titulo = resultado.titulo
                )
            )
        }
    }

    fun consumirEventoConversao() {
        _uiState.update { it.copy(conversionDone = null) }
    }

    fun setArquivoSelecionado(uri: Uri?, nome: String) {
        _uiState.update { it.copy(arquivoSelecionadoUri = uri, arquivoSelecionadoNome = nome) }
    }

    fun setPastaDestino(uri: Uri?) {
        _uiState.update { it.copy(pastaDestinoUri = uri) }
    }

    fun setUltimoAudio(uri: Uri?) {
        _uiState.update { it.copy(ultimoAudioUri = uri) }
    }

    fun setProcessando(ativo: Boolean) {
        _uiState.update { it.copy(processando = ativo) }
    }

    fun setProgresso(pct: Int, mensagem: String, runToken: String? = null) {
        _uiState.update { it.copy(progressoPct = pct, statusMessage = mensagem, progressoRunToken = runToken) }
    }

    fun cancelarProcessamento() {
        ControleDaConversao.pedirCancelamento(getApplication())
        setProcessando(false)
        conversionNotif.cancelar()
        _uiState.update { it.copy(statusMessage = getApplication<Application>().getString(R.string.status_conversion_canceled)) }
    }

    // ── Player Principal ──────────────────────────────────────────────────────

    fun iniciarPlayer(caminho: String, nome: String, posicaoMs: Long? = null) {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_INICIAR
            putExtra(AudioPlayerService.EXTRA_CAMINHO, caminho)
            putExtra(AudioPlayerService.EXTRA_NOME, nome)
            posicaoMs?.let { putExtra(AudioPlayerService.EXTRA_POSICAO_MS, it) }
        }
        ctx.startForegroundService(intent)
    }

    fun pararPlayer() {
        val ctx = getApplication<Application>()
        ctx.startService(Intent(ctx, AudioPlayerService::class.java).apply {
            action = PlayerNotificationManager.ACTION_FECHAR
        })
    }

    fun alternarPlayPause() {
        val ctx = getApplication<Application>()
        ctx.startService(Intent(ctx, AudioPlayerService::class.java).apply {
            action = PlayerNotificationManager.ACTION_PLAY_PAUSE
        })
    }

    // alternarPlayPause, seekPlayer, seekRelativo, aplicarVelocidade are called
    // directly in the Activity via AudioPlayerService binding - not needed in ViewModel.

    // ── Player de Amostra (Preview) ───────────────────────────────────────────

    /**
     * Fala EXATAMENTE [texto] com a voz/motor indicados (usado para ouvir uma pronúncia do dicionário;
     * a prévia comum de voz pode tocar um clipe fixo em vez do texto).
     */
    fun ouvirTexto(voz: String, ritmo: Int, motor: String, texto: String) {
        if (_uiState.value.amostraGerando || texto.isBlank()) return
        _uiState.update { it.copy(amostraGerando = true, statusMessage = getApplication<Application>().getString(R.string.status_gerando_amostra)) }
        val geracao = geracaoDaAmostra.value
        jobDaAmostra = viewModelScope.launch {
            val app = getApplication<android.app.Application>()
            val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
            val caminho = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.jonjonesbr.audiobookgen.tts.TtsSynthesizer.paraPreviaPronuncia(motorEfetivo, app, pythonEngine)
                    .synthesize(texto, voz, ritmo)
            }
            // Pedido cancelado por pararPreview: não toca nem mexe no "gerando" (rb-24).
            if (geracao != geracaoDaAmostra.value) return@launch
            if (caminho != null) {
                // A prévia começa antes de soltar "gerando": não existe instante com os dois falsos (rb-24).
                iniciarPreview(caminho)
                _uiState.update { it.copy(amostraGerando = false, statusMessage = " " + getApplication<Application>().getString(R.string.amostra_pronta)) }
            } else {
                _uiState.update { it.copy(amostraGerando = false, statusMessage = getApplication<Application>().getString(R.string.status_amostra_falha)) }
            }
        }
    }

    fun iniciarPreview(caminho: String) = playerUseCase.iniciarPreview(caminho)

    /**
     * Para a prévia e cancela a amostra em geração: quem esperava "gerando" acabar é liberado agora, e a geração
     * que ainda volta não toca (rb-24).
     */
    fun pararPreview() {
        geracaoDaAmostra.value++
        jobDaAmostra?.cancel()
        jobDaAmostra = null
        _uiState.update {
            if (it.amostraGerando) it.copy(amostraGerando = false, statusMessage = "") else it
        }
        playerUseCase.pararPreview()
    }

    override fun onCleared() {
        super.onCleared()
        observacaoJob?.cancel()
        playerUseCase.release()
    }
}
