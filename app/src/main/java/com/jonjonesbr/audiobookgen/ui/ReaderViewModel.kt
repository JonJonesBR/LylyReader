package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.HistoricoDeTrechos
import com.jonjonesbr.audiobookgen.domain.PontoDeNarracao
import com.jonjonesbr.audiobookgen.domain.fraseNoAudiobook

import com.jonjonesbr.audiobookgen.domain.comAparencia
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.ESPACO_NIVEL_MAX
import com.jonjonesbr.audiobookgen.domain.ESPACO_NIVEL_PADRAO
import com.jonjonesbr.audiobookgen.domain.FonteLeitura
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TextoNarravelDoLivro
import com.jonjonesbr.audiobookgen.domain.reconstruirCapitulos
import com.jonjonesbr.audiobookgen.data.MigracaoDaPosicao
import com.jonjonesbr.audiobookgen.util.EditableTextPolicy
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.TextoBuscavel
import com.jonjonesbr.audiobookgen.util.indiceInicialBusca
import com.jonjonesbr.audiobookgen.util.normalizarConsulta
import com.jonjonesbr.audiobookgen.util.ocorrenciasBusca
import com.jonjonesbr.audiobookgen.util.posicaoResultadoBusca
import com.jonjonesbr.audiobookgen.util.prepararParaBusca
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Estado do painel de capítulos guardado na troca de configuração (rb-18). [primeiroCapitulo] é o índice, na lista
 * completa, do primeiro capítulo visível do painel; [capituloAtual] é o que estava em negrito e marcado como lido.
 */
data class PainelCapitulosAoGirar(val primeiroCapitulo: Int, val capituloAtual: Int)

class ReaderViewModel(app: Application) : AndroidViewModel(app) {

    private val extractUseCase = ExtractTextUseCase(app)

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    // Caminho do arquivo aberto no leitor - usado para verificar se o sync é relevante
    private var caminhoArquivoAtual: String = ""

    private var extracaoJob: Job? = null
    private var limpezaJob: Job? = null

    // Job de scroll sync
    private var syncJob: Job? = null

    // Capítulos marcados para converter (FAB e painel). Fica aqui para sobreviver à rotação da tela.
    val capitulosSelecionados: MutableSet<Int> = linkedSetOf()

    // A pílula da limpeza aparece uma vez por abertura do leitor. Também fica aqui, para não voltar ao girar.
    var pilulaDaLimpezaMostrada = false

    // Painel de capítulos aberto quando a tela girou (rb-18): a Activity nova o reabre no mesmo estado.
    // Nulo = não reabrir (o usuário fechou o painel, ou a tela saiu). Só o ReaderCapitulosController mexe nele.
    var painelCapitulosAoGirar: PainelCapitulosAoGirar? = null
    internal var historicoDeTrechos = HistoricoDeTrechos()
        private set

    // ── Extração ──────────────────────────────────────────────────────────────

    fun carregarArquivo(caminho: String) {
        // Ao girar a tela durante a extração, a nova Activity observa a mesma tarefa.
        if (caminho == caminhoArquivoAtual && extracaoJob?.isActive == true) return
        extracaoJob?.cancel()
        limpezaJob?.cancel()
        // As duas estruturas guardam referências ao texto inteiro do livro anterior.
        syncJob?.cancel()
        ancorasCache = null
        synchronized(lockCacheBusca) { cacheBusca = null }
        caminhoArquivoAtual = caminho
        historicoDeTrechos = HistoricoDeTrechos()
        buscaGeracao++
        buscaJob?.cancel()
        _uiState.update {
            it.copy(
                carregando = true, erro = null, texto = null, textoOriginalBruto = null, textoLimpo = null,
                limpandoTexto = false, spansRemovidos = emptyList(), temEdicoes = false,
                buscaResultados = emptyList(), buscaIndiceAtual = -1, selecaoInicio = null, selecaoFim = null
            )
        }
        extracaoJob = viewModelScope.launch {
            when (val result = extractUseCase.invoke(caminho)) {
                is ExtractionResult.Success -> {
                    // limpandoTexto já junto com o texto: quem lê o estado nunca vê o texto bruto "pronto" antes de a
                    // limpeza começar (o "Continuar" da leitura guiada espera o texto limpo, cujo índice foi o salvo).
                    _uiState.update {
                        it.copy(carregando = false, texto = result.texto, limpandoTexto = true)
                    }
                    executarLimpeza(java.io.File(caminho).extension.lowercase())
                    iniciarSync()
                }
                is ExtractionResult.Error -> {
                    _uiState.update { it.copy(carregando = false, erro = result.mensagem) }
                }
            }
        }
    }

    // ── Seleção de trecho ─────────────────────────────────────────────────────

    fun onParagrafoLongPress(indice: Int) {
        _uiState.update { it.copy(selecaoInicio = indice, selecaoFim = indice) }
    }

    fun onParagrafoToque(indice: Int) {
        val state = _uiState.value
        val inicio = state.selecaoInicio
        val fim = state.selecaoFim

        if (inicio == null) return // sem seleção ativa

        when {
            indice == fim -> {
                // Toque no próprio fim: contrai para o início
                _uiState.update { it.copy(selecaoFim = inicio) }
            }
            indice > (fim ?: inicio) -> {
                // Estende para frente
                _uiState.update { it.copy(selecaoFim = indice) }
            }
            indice < inicio -> {
                // Fora do range: reinicia
                _uiState.update { it.copy(selecaoInicio = indice, selecaoFim = indice) }
            }
            else -> {
                // Dentro do range: contrai até aqui
                _uiState.update { it.copy(selecaoFim = indice) }
            }
        }
    }

    fun selecionarCapitulo(indiceCapitulo: Int) {
        val texto = textoEfetivo() ?: return
        val cap = texto.capitulos.getOrNull(indiceCapitulo) ?: return
        _uiState.update {
            it.copy(
                selecaoInicio = cap.indiceParagrafoInicio,
                selecaoFim = cap.indiceParagrafoFim
            )
        }
    }

    fun limparSelecao() {
        _uiState.update { it.copy(selecaoInicio = null, selecaoFim = null) }
    }

    fun navegarParaCapitulo(indiceCapitulo: Int) {
        _uiState.update { it.copy(capituloAtivo = indiceCapitulo) }
    }

    // ── Aparência ─────────────────────────────────────────────────────────────

    fun setTamanhoFonte(sp: Float) = _uiState.update { it.copy(tamanhoFonte = sp) }
    fun setEspacamento(mult: Float) = _uiState.update { it.copy(espacamento = mult) }
    fun aplicarCores(base: Int, cores: com.jonjonesbr.audiobookgen.domain.CoresLeitura) =
        _uiState.update { it.copy(corDestaque = base, coresLeitura = cores) }

    fun setTema(tema: TemaLeitura) = _uiState.update { it.copy(tema = tema) }

    // ── Scroll sync ───────────────────────────────────────────────────────────

    /** Para o acompanhamento do audiobook (a leitura guiada assumiu) sem apagar o parágrafo em destaque. */
    fun pausarStandardSync() {
        syncJob?.cancel()
        syncJob = null
        // Sem isso o syncAtivo do audiobook ficava ligado e o leitor seguia rolando por ele durante a guiada.
        if (_uiState.value.syncAtivo) _uiState.update { it.copy(syncAtivo = false) }
    }

    fun retomarSync() {
        iniciarSync()
    }

    fun setParagrafoSyncAtual(indice: Int) {
        _uiState.update { it.copy(paragrafoSyncAtual = indice) }
    }

    fun setProgressPct(pct: Float) {
        _uiState.update { it.copy(progressPct = pct) }
    }

    /** Âncoras de sincronia (trecho do MP3 → caractere do livro) do audiobook, calculadas uma vez por MP3 e texto. */
    private var ancorasCache: Triple<
        String, com.jonjonesbr.audiobookgen.domain.TextoExtraido, List<Pair<Long, Int>>
    >? = null

    // A sincronização da tela e a troca de modo podem pedir o índice do livro ao mesmo tempo.
    private val calculoDasAncoras = Mutex()

    private suspend fun ancorasDoAudiobook(
        mp3: String,
        texto: com.jonjonesbr.audiobookgen.domain.TextoExtraido,
    ): List<Pair<Long, Int>> = calculoDasAncoras.withLock {
        ancorasCache?.let { (m, t, a) -> if (m == mp3 && t === texto) return@withLock a }
        val ancoras = withContext(Dispatchers.Default) {
            val trechos = com.jonjonesbr.audiobookgen.data.SincroniaAudioStore.carregar(getApplication(), mp3)
            com.jonjonesbr.audiobookgen.domain.ancorasDeSincronia(trechos, texto)
        }
        ancorasCache = Triple(mp3, texto, ancoras)
        ancoras
    }

    internal suspend fun posicaoParaOuvir(mp3: String, indice: Int, guiada: PosicaoGuiada?): Long? {
        val texto = textoEfetivo() ?: return null
        val ancoras = ancorasDoAudiobook(mp3, texto)
        return if (guiada != null) guiada.tempoNoAudio(mp3, texto, ancoras)
        else com.jonjonesbr.audiobookgen.domain.posicaoNoAudiobook(indice, texto, ancoras)
    }

    /** Só o arquivo vinculado pode determinar a frase, mesmo quando dois livros têm o mesmo título. */
    internal suspend fun pontoDoAudioAtual(): PontoDeNarracao? {
        val audio = PlayerStateHolder.state.value
        val disponivel = audio.isVisible && audio.duration > 0 && audio.erroMensagem == null
        val texto = textoEfetivo()
        val mp3 = com.jonjonesbr.audiobookgen.data.LinkedBookStore.mp3Vinculado(getApplication(), caminhoArquivoAtual)
        if (!disponivel || texto == null || mp3 != audio.caminho) return null
        val ancoras = ancorasDoAudiobook(audio.caminho, texto)
        return withContext(Dispatchers.Default) { fraseNoAudiobook(audio, texto, ancoras) }
    }

    private fun iniciarSync() {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            val nomeArquivo = java.io.File(caminhoArquivoAtual).nameWithoutExtension
            PlayerStateHolder.state.collect { playerState ->
                val texto = textoEfetivo() ?: return@collect

                // O audiobook gerado deste livro (vínculo gravado na conversão); o nome só vale para MP3 sem vínculo.
                val mp3DoLivro = com.jonjonesbr.audiobookgen.data.LinkedBookStore
                    .mp3Vinculado(getApplication(), caminhoArquivoAtual)
                val coincide = (mp3DoLivro != null && playerState.caminho == mp3DoLivro) ||
                    playerState.trackName.contains(nomeArquivo, ignoreCase = true) ||
                    nomeArquivo.contains(playerState.trackName, ignoreCase = true)

                if (!playerState.isPlaying || !coincide || playerState.duration == 0) {
                    if (_uiState.value.syncAtivo) {
                        _uiState.update { it.copy(syncAtivo = false, paragrafoSyncAtual = -1) }
                    }
                    return@collect
                }

                val ancoras = if (mp3DoLivro != null && playerState.caminho == mp3DoLivro) {
                    ancorasDoAudiobook(mp3DoLivro, texto)
                } else {
                    emptyList()
                }
                val paragrafoAtual = com.jonjonesbr.audiobookgen.domain.paragrafoNoAudiobook(
                    playerState.currentPosition.toLong(), playerState.duration.toLong(),
                    playerState.capitulos, texto, ancoras,
                ).coerceAtLeast(0)

                val current = _uiState.value
                if (!current.syncAtivo || current.paragrafoSyncAtual != paragrafoAtual) {
                    _uiState.update {
                        it.copy(syncAtivo = true, paragrafoSyncAtual = paragrafoAtual)
                    }
                }
            }
        }
    }

    // ── Salvar preferências de aparência ─────────────────────────────────────

    fun carregarPreferencias(prefs: AppPrefs) {
        _uiState.update {
            it.copy(
                tamanhoFonte = prefs.readerFonte,
                espacamento = prefs.readerEspacamento,
                tema = TemaLeitura.entries[prefs.readerTema],
                fonte = FonteLeitura.porNome(prefs.readerFonteTipo),
                espacoLetras = prefs.readerEspacoLetras.coerceIn(ESPACO_NIVEL_PADRAO, ESPACO_NIVEL_MAX),
                espacoParagrafos = prefs.readerEspacoParagrafos.coerceIn(ESPACO_NIVEL_PADRAO, ESPACO_NIVEL_MAX),
                margemNivel = prefs.readerMargemNivel,
                alinhamento = com.jonjonesbr.audiobookgen.domain.AlinhamentoTexto.porNome(prefs.readerAlinhamento),
                rolagemHorizontal = prefs.readerRolagemHorizontal,
                coresLeitura = prefs.coresLeitura,
                corDestaque = prefs.readerCorDestaque
            )
        }
    }

    fun salvarPreferencias(prefs: AppPrefs) {
        val state = _uiState.value
        prefs.salvarAparenciaLeitor(
            fonte = state.tamanhoFonte,
            espacamento = state.espacamento,
            temaOrdinal = state.tema.ordinal,
            fonteTipo = state.fonte,
            margemNivel = state.margemNivel,
            rolagemHorizontal = state.rolagemHorizontal,
            espacoLetras = state.espacoLetras,
            espacoParagrafos = state.espacoParagrafos
        )
        prefs.readerAlinhamento = state.alinhamento.name
        prefs.coresLeitura = state.coresLeitura
        prefs.readerCorDestaque = state.corDestaque
    }

    internal fun aplicarAparencia(json: String) = _uiState.update { it.comAparencia(json) }

    fun setFonte(fonte: FonteLeitura) = _uiState.update { it.copy(fonte = fonte) }

    /** @param nivel 0=normal, 1=médio, 2=largo (fora do intervalo é ignorado). */
    fun setEspacoLetras(nivel: Int) {
        if (nivel !in ESPACO_NIVEL_PADRAO..ESPACO_NIVEL_MAX) return
        _uiState.update { it.copy(espacoLetras = nivel) }
    }

    /** @param nivel 0=normal, 1=médio, 2=largo (fora do intervalo é ignorado). */
    fun setEspacoParagrafos(nivel: Int) {
        if (nivel !in ESPACO_NIVEL_PADRAO..ESPACO_NIVEL_MAX) return
        _uiState.update { it.copy(espacoParagrafos = nivel) }
    }

    fun setAlinhamento(alinhamento: com.jonjonesbr.audiobookgen.domain.AlinhamentoTexto) =
        _uiState.update { it.copy(alinhamento = alinhamento) }

    fun setRolagemHorizontal(horizontal: Boolean) =
        _uiState.update { it.copy(rolagemHorizontal = horizontal) }

    /** @param nivel 0=estreita, 1=média, 2=larga (fora do intervalo é ignorado). */
    fun setMargemNivel(nivel: Int) {
        if (nivel !in 0..2) return
        _uiState.update { it.copy(margemNivel = nivel) }
    }

    // ── Limpeza de texto ──────────────────────────────────────────────────────

    fun executarLimpeza(formato: String) {
        // Sempre operar sobre o texto original bruto para que a blacklist e todos os
        // filtros sejam aplicados desde o início, e não sobre texto já processado.
        val textoOriginal = _uiState.value.textoOriginalBruto
            ?: _uiState.value.texto
            ?: return
        val textoAtual = textoOriginal
        // Partindo do original guardado, edições manuais e exclusões feitas depois ficam para trás.
        val descartaEdicoes = _uiState.value.textoOriginalBruto != null
        // Primeira limpeza desta abertura: a posição salva pode ter sido gravada com outra divisão do texto.
        val primeiraDaAbertura = _uiState.value.textoOriginalBruto == null
        val caminho = caminhoArquivoAtual

        limpezaJob?.cancel()
        _uiState.update { it.copy(limpandoTexto = true) }
        limpezaJob = viewModelScope.launch {
            try {
                val (textoLimpo, totalLinhasRemovidas) =
                    TextoNarravelDoLivro(getApplication()).limpar(caminho, textoAtual, formato)
                if (primeiraDaAbertura) migrarPosicaoSalva(caminho, textoLimpo.paragrafos.size)

                _uiState.update {
                    it.copy(
                        // Preserva o original bruto na primeira limpeza para que
                        // "Refazer Limpeza" sempre parta do zero (não do já-processado)
                        textoOriginalBruto = it.textoOriginalBruto ?: textoAtual,
                        textoLimpo = textoLimpo,
                        spansRemovidos = emptyList(),
                        relatorioLinhasRemovidas = totalLinhasRemovidas,
                        temEdicoes = if (descartaEdicoes) false else it.temEdicoes,
                        limpandoTexto = false
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Erro na limpeza de texto: ${e.message}", e)
                _uiState.update { it.copy(limpandoTexto = false) }
            }
        }
    }

    /**
     * PDF com posição salva em outro total de parágrafos (passou a ser dividido de outro jeito): reescala posição,
     * marcadores e destaques (regra em [MigracaoDaPosicao]) antes de o texto chegar à tela.
     */
    private fun migrarPosicaoSalva(caminho: String, totalAtual: Int) {
        MigracaoDaPosicao.migrarSePdf(getApplication(), caminho, totalAtual)
    }

    fun ativarModoEdicao() {
        _uiState.update { it.copy(modoEdicao = true, mostrandoAlteracoes = false) }
    }

    fun excluirOcorrencias(trecho: String) {
        val textoAtual = textoEfetivo() ?: return
        if (trecho.isBlank()) return
        salvarNaBlacklist(trecho)
        viewModelScope.launch {
            try {
                val resultado = withContext(Dispatchers.IO) {
                    // O texto pode ter vindo do cache, sem o Python ter sido iniciado nesta sessão
                    val motor = com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase(getApplication<Application>())
                    check(motor.inicializarMotorSeNecessario()) { "Motor Python indisponível para excluir ocorrências" }
                    Python.getInstance()
                        .getModule("smart_cleaner")
                        .callAttr("remove_global_occurrences", textoAtual.paragrafos.map { it.texto }, trecho)
                        .asList()
                }
                if (textoEfetivo() !== textoAtual) return@launch
                var offset = 0
                val paragrafos = resultado[0].asList().mapIndexedNotNull { indice, pyTexto ->
                    val texto = pyTexto.toString().trim()
                    if (texto.isBlank()) return@mapIndexedNotNull null
                    textoAtual.paragrafos[indice].copy(texto = texto, charOffset = offset).also {
                        offset += texto.length + 2
                    }
                }
                _uiState.update {
                    it.copy(
                        textoLimpo = TextoExtraido(
                            capitulos = reconstruirCapitulos(textoAtual.capitulos, paragrafos),
                            paragrafos = paragrafos,
                            totalChars = offset
                        ),
                        relatorioLinhasRemovidas = it.relatorioLinhasRemovidas + resultado[1].toInt(),
                        temEdicoes = true
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ReaderViewModel", "Erro ao excluir ocorrencias: ${e.message}", e)
                // Antes falhava em silêncio: o botão "excluir" parecia não fazer nada.
                android.widget.Toast.makeText(
                    getApplication<Application>(),
                    com.jonjonesbr.audiobookgen.R.string.erro_excluir_ocorrencias,
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun salvarNaBlacklist(trecho: String) {
        // NonCancellable: sair do leitor logo em seguida limpa o ViewModel e não pode perder a gravação.
        viewModelScope.launch(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            com.jonjonesbr.audiobookgen.data.BlacklistStore(getApplication()).add(trecho)
        }
    }

    fun desativarModoEdicao() {
        _uiState.update { it.copy(modoEdicao = false) }
    }

    fun toggleMostrarAlteracoes() {
        _uiState.update { it.copy(mostrandoAlteracoes = !it.mostrandoAlteracoes, modoEdicao = false) }
    }

    fun atualizarParagrafoEditado(indice: Int, novoTexto: String) {
        _uiState.update { state ->
            val atual = state.textoLimpo ?: state.texto ?: return@update state
            val paragrafo = atual.paragrafos.getOrNull(indice) ?: return@update state
            if (paragrafo.texto == novoTexto) return@update state

            val atualizado = EditableTextPolicy.updateParagraph(atual, indice, novoTexto)

            if (state.textoLimpo != null) {
                state.copy(textoLimpo = atualizado, temEdicoes = true)
            } else {
                state.copy(texto = atualizado, temEdicoes = true)
            }
        }
    }

    fun textoEfetivo(): TextoExtraido? = _uiState.value.let { it.textoLimpo ?: it.texto }

    // ── Busca (T4.1) ──────────────────────────────────────────────────────────

    fun toggleBusca() {
        historicoDeTrechos.encerrarBusca()
        val visivel = !_uiState.value.buscaVisivel
        buscaGeracao++
        buscaJob?.cancel()
        _uiState.update {
            it.copy(
                buscaVisivel = visivel,
                buscaQuery = "",
                buscaResultados = emptyList(),
                buscaIndiceAtual = -1
            )
        }
        if (!visivel) synchronized(lockCacheBusca) { cacheBusca = null }
        if (!visivel) adapter?.let { a ->
            a.buscaResultados = emptyList(); a.buscaIndiceAtual = -1; a.buscaTrechos = emptyMap()
            a.notifyDataSetChanged()
        }
    }

    /**
     * Busca com debounce: a consulta espera [DEBOUNCE_BUSCA_MS] sem digitação antes de filtrar.
     * Ignora maiúsculas, acentos, tipo de aspas e espaços repetidos; o primeiro resultado mostrado
     * é o primeiro a partir de [paragrafoNaTela] (onde o leitor está), não o do começo do livro.
     */
    fun buscarTexto(query: String, paragrafoNaTela: Int = 0) {
        val texto = textoEfetivo() ?: return
        val paragrafos = texto.paragrafos
        buscaJob?.cancel()
        val geracao = ++buscaGeracao
        val consulta = normalizarConsulta(query)
        // Durante o debounce, não ofereça a lista anterior nem anuncie "sem resultados".
        _uiState.update { it.copy(buscaQuery = "", buscaResultados = emptyList(), buscaIndiceAtual = -1) }
        adapter?.takeIf { it.buscaResultados.isNotEmpty() }?.let {
            it.buscaResultados = emptyList(); it.buscaIndiceAtual = -1; it.buscaTrechos = emptyMap()
            it.notifyDataSetChanged()
        }
        if (consulta.isEmpty()) return
        buscaJob = viewModelScope.launch {
            delay(DEBOUNCE_BUSCA_MS)
            val resultado = withContext(Dispatchers.Default) {
                val cacheValido = synchronized(lockCacheBusca) {
                    cacheBusca?.takeIf { it.origem === paragrafos }
                }
                val preparados = cacheValido?.preparados ?: prepararParagrafosParaBusca(
                    paragrafos = paragrafos,
                    conferirCancelamento = ::ensureActive
                )
                val trechos = buildMap<Int, List<IntRange>> {
                    preparados.forEachIndexed { i, p ->
                        // Cada tecla cancela a busca anterior; o laço precisa conferir isso, senão roda até o fim.
                        if (i % BUSCA_CONFERE_CANCELAMENTO_A_CADA == 0) ensureActive()
                        val achados = ocorrenciasBusca(p, consulta)
                        if (achados.isNotEmpty()) put(i, achados)
                    }
                }
                ResultadoBusca(preparados, cacheValido == null, trechos)
            }
            if (geracao == buscaGeracao && textoEfetivo()?.paragrafos === paragrafos) {
                if (resultado.preparouAgora) {
                    synchronized(lockCacheBusca) {
                        cacheBusca = CacheBuscaPreparada(paragrafos, resultado.preparados)
                    }
                }
                // buildMap preserva a ordem em que os parágrafos foram percorridos.
                val resultados = resultado.trechos.keys.toList()
                val indiceAtual = indiceInicialBusca(resultados, paragrafoNaTela)
                _uiState.update {
                    it.copy(buscaQuery = query, buscaResultados = resultados, buscaIndiceAtual = indiceAtual)
                }
                adapter?.let {
                    it.buscaResultados = resultados
                    it.buscaIndiceAtual = indiceAtual
                    it.buscaTrechos = resultado.trechos
                    it.notifyDataSetChanged()
                }
            }
        }
    }

    // Par (referência original + preparados) guardado para não refazer o trabalho a cada tecla.
    private val lockCacheBusca = Any()
    private var cacheBusca: CacheBuscaPreparada? = null
    private var buscaGeracao: Long = 0L

    fun navegarBusca(direcao: Int) {
        val resultados = _uiState.value.buscaResultados
        if (resultados.isEmpty()) return
        val atual = _uiState.value.buscaIndiceAtual
        val novo = when (direcao) {
            1 -> if (atual + 1 < resultados.size) atual + 1 else 0
            -1 -> if (atual - 1 >= 0) atual - 1 else resultados.size - 1
            else -> atual
        }
        selecionarResultadoBusca(novo)
    }

    internal fun selecionarResultadoBusca(novo: Int) {
        val resultados = _uiState.value.buscaResultados
        if (novo !in resultados.indices) return
        val atual = _uiState.value.buscaIndiceAtual
        _uiState.update { it.copy(buscaIndiceAtual = novo) }
        adapter?.let { a ->
            // Só o parágrafo que deixou de ser o "atual" e o novo mudam de cor: repinta esses dois
            // em vez da lista inteira (notifyDataSetChanged) a cada Anterior/Próximo.
            val posAnterior = posicaoResultadoBusca(resultados, atual)
            val posNova = posicaoResultadoBusca(resultados, novo)
            a.buscaResultados = resultados
            a.buscaIndiceAtual = novo
            listOfNotNull(posAnterior, posNova).distinct().forEach { a.notifyItemChanged(it) }
        }
    }

    private var adapter: ParagrafoAdapter? = null

    // Job da busca em andamento (debounce + filtro); cancelado a cada tecla
    private var buscaJob: Job? = null

    fun registrarAdapter(adapter: ParagrafoAdapter) {
        this.adapter = adapter
    }

    /** A tela que criou o [adapter] foi destruída (girar a tela, fechar): não segura mais a lista antiga. */
    fun soltarAdapter(adapter: ParagrafoAdapter) {
        if (this.adapter === adapter) this.adapter = null
    }

    override fun onCleared() {
        super.onCleared()
        syncJob?.cancel()
    }

    companion object {
        /** Espera após a última tecla antes de filtrar os parágrafos (ms). */
        private const val DEBOUNCE_BUSCA_MS = 250L
    }
}

/** Parágrafos entre duas conferências de cancelamento na busca (cada tecla cancela a anterior). */
internal const val BUSCA_CONFERE_CANCELAMENTO_A_CADA = 200

/**
 * Prepara os parágrafos para busca construindo uma lista local, conferindo cancelamento
 * a cada [intervaloCancelamento] parágrafos. Não segura monitor nem devolve lista parcial.
 */
internal fun prepararParagrafosParaBusca(
    paragrafos: List<Paragrafo>,
    intervaloCancelamento: Int = BUSCA_CONFERE_CANCELAMENTO_A_CADA,
    conferirCancelamento: () -> Unit = {},
    preparar: (String) -> TextoBuscavel = ::prepararParaBusca
): List<TextoBuscavel> {
    require(intervaloCancelamento > 0) { "intervaloCancelamento deve ser positivo" }
    val preparados = ArrayList<TextoBuscavel>(paragrafos.size)
    paragrafos.forEachIndexed { i, paragrafo ->
        if (i % intervaloCancelamento == 0) conferirCancelamento()
        preparados.add(preparar(paragrafo.texto))
    }
    return preparados
}

private class CacheBuscaPreparada(
    val origem: List<Paragrafo>,
    val preparados: List<TextoBuscavel>
)

private class ResultadoBusca(
    val preparados: List<TextoBuscavel>,
    val preparouAgora: Boolean,
    val trechos: Map<Int, List<IntRange>>
)
