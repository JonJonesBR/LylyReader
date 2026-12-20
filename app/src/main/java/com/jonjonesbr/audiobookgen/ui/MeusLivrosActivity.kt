package com.jonjonesbr.audiobookgen.ui

import android.app.ActivityOptions
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.tabs.TabLayout
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.marcarComoBotao
import android.util.Log
import com.jonjonesbr.audiobookgen.util.mensagemDeErro
import com.jonjonesbr.audiobookgen.util.expandirEmPaisagem
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import com.jonjonesbr.audiobookgen.data.ResolutorAudioDoLivro
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.AbaBiblioteca
import com.jonjonesbr.audiobookgen.domain.LivroDeExemploRegras
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrdemBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.continuar
import com.jonjonesbr.audiobookgen.domain.ehFormatoSuportado
import com.jonjonesbr.audiobookgen.domain.filtrar
import com.jonjonesbr.audiobookgen.domain.ordenar
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Abre direto o painel "Adicionar" (usado pela lição 1 da central "Aprender o app"). */
const val EXTRA_ABRIR_ADICIONAR = "extra_abrir_adicionar"

/**
 * Meus livros: tudo que foi importado ou baixado (arquivos em `filesDir/livros`), com abas, busca, ordenação, cartão
 * "Continuar", capas e ações por livro. Ver Fase N do plano.
 */
class MeusLivrosActivity : BasePlayerActivity() {

    private val atualizacaoController = AtualizacaoAppController(this)

    private val dialogos = DialogosAbertos(this)
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)

    /** Aviso de cofre recriado ainda sem resposta (sobrevive a girar a tela). */
    private var avisoCofrePendente = false
    private var dialogoCofre: AlertDialog? = null

    private lateinit var adapter: BibliotecaAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var layoutVazio: View
    private lateinit var tvVazioTitulo: TextView
    private lateinit var tvVazioTexto: TextView
    private lateinit var btnExemplo: android.widget.Button
    private var suprimirDica = false
    private var ofertandoVozes = false
    private lateinit var etBusca: EditText
    private lateinit var tvTitulo: TextView
    private lateinit var progresso: ProgressBar
    private lateinit var fab: ExtendedFloatingActionButton

    private var todos: List<LivroBiblioteca> = emptyList()
    /** Progresso e "tem áudio" por livro, calculados fora da thread principal em [carregar]. */
    private var progressos: Map<String, Float?> = emptyMap()
    private var audios: Map<String, Boolean> = emptyMap()
    private var cargaJob: Job? = null
    /** Livro do cartão "Continuar" (null quando o cartão não aparece). */
    private var caminhoContinuar: String? = null

    /** Audiobook pronto do livro do cartão "Continuar" (calculado em [aplicar], não a cada tique do player). */
    private var mp3Continuar: String? = null
    private var audioContinuar: Pair<String, EstadoAudioDoLivro>? = null
    private var ultimoCaminhoPlayerObservado: String? = null
    private var consultaAudioJob: Job? = null
    private var consultaAudioToken: Long = 0L
    private var livroVerificandoAudioId: String? = null
    private var livroParaRevincularAudio: LivroBiblioteca? = null
    private var aba = AbaBiblioteca.TODOS
    private val estante = ColecoesBiblioteca(this, dialogos, ::carregar)
    private val retomada: DetalhesDaRetomada by lazy {
        DetalhesDaRetomada(this, appPrefs) { if (caminhoContinuar == it) aplicar() }
    }
    private var consulta = ""
    private var ordem = OrdemBiblioteca.RECENTES
    private var buscando = false

    private val appPrefs by lazy { AppPrefs(this) }

    private val seletorArquivos =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) importar(uris.map { it to null })
        }

    private val seletorPasta =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let { importarPasta(it) }
        }

    private val seletorAudioRevincular =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val alvo = livroParaRevincularAudio
            livroParaRevincularAudio = null
            if (uri != null && alvo != null) {
                lifecycleScope.launch {
                    AcoesDoLivro.vincularAudioSelecionado(this@MeusLivrosActivity, alvo, uri)
                    if (!isFinishing && !isDestroyed) carregar()
                }
            }
        }

    private val pedidoNotificacoes =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** A busca de livros já grava na biblioteca; ao voltar só é preciso recarregar a lista. */
    private val buscaLivros =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { carregar() }

    /** Primeiro acesso "Escolha seu livro": a tela devolve o caminho escolhido e aqui se usa a ação já existente. */
    private val escolhaPrimeiroLivro =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { resultado ->
            when (resultado.data?.getStringExtra(EscolhaPrimeiroLivroActivity.EXTRA_ESCOLHA)) {
                EscolhaPrimeiroLivroActivity.ESCOLHA_APARELHO -> seletorArquivos.launch(TIPOS_MIME)
                EscolhaPrimeiroLivroActivity.ESCOLHA_BIBLIOTECA -> buscaLivros.launch(Intent(this, BuscarLivrosActivity::class.java))
                EscolhaPrimeiroLivroActivity.ESCOLHA_LINK -> mostrarDialogoLink()
                EscolhaPrimeiroLivroActivity.ESCOLHA_EXEMPLO -> abrirLivroDeExemplo()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        avisoCofrePendente = savedInstanceState?.getBoolean(ESTADO_AVISO_COFRE, false) ?: false
        setContentView(R.layout.activity_meus_livros)
        configurarMiniPlayerBotoes()
        NavegacaoPrincipal.configurar(this, AbaPrincipal.BIBLIOTECA)
        // Fase N: leva uma única vez os livros do cache para a biblioteca; onboarding e novidades da versão (antes na tela inicial antiga).
        com.jonjonesbr.audiobookgen.data.MigracaoBiblioteca.iniciarSeNecessario(applicationContext)
        // Aberto depois de uma atualização: o aviso "atualizado, toque para abrir" já não é preciso.
        com.jonjonesbr.audiobookgen.service.ReceptorAppAtualizado.limparAviso(this)
        if (!appPrefs.onboardingDone) startActivity(Intent(this, OnboardingActivity::class.java))
        else {
            ReleaseNotesDialog.mostrarSeNecessario(this)
            if (!ReleaseNotesDialog.pendente(this)) {
                atualizacaoController.verificarAutomaticamente()
            }
        }

        recycler = findViewById(R.id.recyclerBib)
        layoutVazio = findViewById(R.id.layoutVazioBib)
        tvVazioTitulo = findViewById(R.id.tvVazioTituloBib)
        tvVazioTexto = findViewById(R.id.tvVazioTextoBib)
        btnExemplo = findViewById(R.id.btnExemploBib)
        btnExemplo.setOnClickListener { abrirLivroDeExemplo() }
        etBusca = findViewById(R.id.etBuscaBib)
        tvTitulo = findViewById(R.id.tvTituloBib)
        progresso = findViewById(R.id.pbBib)
        fab = findViewById(R.id.fabAdicionarBib)
        CartaoGerandoAgora.vincular(this)

        ordem = runCatching { OrdemBiblioteca.valueOf(appPrefs.bibliotecaOrdem) }.getOrDefault(OrdemBiblioteca.RECENTES)

        findViewById<ImageButton>(R.id.btnVoltarBib).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnBuscarBib).setOnClickListener { alternarBusca() }
        findViewById<ImageButton>(R.id.btnAtualizarBib).setOnClickListener {
            atualizacaoController.verificarManualmente()
        }
        findViewById<ImageButton>(R.id.btnTemaBib).setOnClickListener { SeletorTemaSheet.mostrar(this) }
        findViewById<ImageButton>(R.id.btnAprenderBib).setOnClickListener {
            startActivity(Intent(this, AprenderActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnOrdenarBib).setOnClickListener { escolherOrdem() }
        fab.setOnClickListener { mostrarAdicionar() }

        val colunas = (resources.displayMetrics.widthPixels / resources.displayMetrics.density / LARGURA_COLUNA_DP)
            .toInt().coerceIn(COLUNAS_MIN, COLUNAS_MAX)
        adapter = BibliotecaAdapter(
            scope = lifecycleScope,
            capaDe = { BibliotecaStore.capaDo(applicationContext, it) },
            onLer = { AcoesDoLivro.abrirNoLeitor(this, it, continuar = false, somenteLeitura = true, comFade = true) },
            onAbrir = ::abrirLivro,
            onMenu = ::mostrarMenuDoLivro,
            onTocar = ::tocarContinuar
        )
        val grade = GridLayoutManager(this, colunas)
        grade.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = adapter.colunasDoItem(position, colunas)
        }
        recycler.layoutManager = grade
        recycler.adapter = adapter

        val tabs = findViewById<TabLayout>(R.id.tabsBib)
        tabs.tabMode = TabLayout.MODE_SCROLLABLE
        tabs.addTab(tabs.newTab().setText(R.string.bib_favoritos))
        tabs.addTab(tabs.newTab().setText(R.string.bib_historico))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                estante.colecao = tab.tag as? String
                aba = AbaBiblioteca.values().getOrNull(tab.position) ?: AbaBiblioteca.TODOS
                aplicar()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        etBusca.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                consulta = s?.toString().orEmpty()
                aplicar()
            }
        })

        // O botão do cartão "Continuar" mostra tocar/pausar conforme a leitura guiada deste livro.
        // Só depois da primeira carga: antes disso a lista vazia mostraria "biblioteca vazia" por um instante.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                GuidedPlaybackBridge.activeState
                    .map { st -> (st?.isPlaying == true) to (st != null) }
                    .distinctUntilChanged()
                    .collect { if (cargaJob?.isCompleted == true) aplicar() }
            }
        }
        // A porcentagem do cartão acompanha o que está tocando: o parágrafo da leitura guiada...
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                GuidedPlaybackBridge.activeState
                    .map { it?.index }
                    .distinctUntilChanged()
                    .collect { if (cargaJob?.isCompleted == true) atualizarProgressoContinuar() }
            }
        }
        // ...ou a posição no audiobook pronto.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state
                    .map { st -> if (st.duration > 0) st.currentPosition.toLong() * POR_MIL / st.duration else -1L }
                    .distinctUntilChanged()
                    .collect { if (cargaJob?.isCompleted == true) atualizarProgressoContinuar() }
            }
        }
        // ...e conforme o audiobook pronto do livro, quando é ele que está tocando.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state
                    .map { st -> st.isPlaying to st.caminho }
                    .distinctUntilChanged()
                    .collect { (_, caminho) ->
                        val novoAudio = caminho.isNotEmpty() &&
                            caminho != ultimoCaminhoPlayerObservado &&
                            caminho != mp3Continuar
                        ultimoCaminhoPlayerObservado = caminho.ifEmpty { null }
                        if (cargaJob?.isCompleted == true) {
                            if (novoAudio) carregar() else aplicar()
                        }
                    }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (buscando) alternarBusca() else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ESTADO_AVISO_COFRE, avisoCofrePendente)
    }

    /**
     * O aviso de cofre recriado sai das preferências na primeira leitura; girar a tela com ele aberto o fecharia para
     * sempre. Por isso fica pendente (e salvo no estado da tela) até o usuário responder.
     */
    private fun mostrarAvisoCofreRecriadoSePreciso() {
        if (dialogoCofre?.isShowing == true) return
        if (!avisoCofrePendente &&
            !com.jonjonesbr.audiobookgen.data.SecurePreferences.consumirAvisoCofreRecriado(this)
        ) return
        avisoCofrePendente = true
        dialogoCofre = AlertDialog.Builder(this)
            .setTitle(R.string.cofre_recriado_titulo)
            .setMessage(R.string.cofre_recriado_msg)
            .setPositiveButton(R.string.cofre_recriado_abrir_ajustes) { _, _ ->
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            .setNegativeButton(R.string.dialog_ok, null)
            .setOnDismissListener { if (!isChangingConfigurations) avisoCofrePendente = false }
            .exibir()
    }

    override fun abaPrincipal() = AbaPrincipal.BIBLIOTECA
    override fun abasInternas(): com.google.android.material.tabs.TabLayout? = findViewById(R.id.tabsBib)

    override fun onResume() {
        super.onResume()
        NavegacaoPrincipal.configurar(this, AbaPrincipal.BIBLIOTECA) // volta de outra tela: realça de novo a aba certa
        mostrarAvisoCofreRecriadoSePreciso()
        // Vindo da central "Aprender o app" (lição "Adicionar um livro").
        if (intent.getBooleanExtra(EXTRA_ABRIR_ADICIONAR, false)) {
            intent.removeExtra(EXTRA_ABRIR_ADICIONAR)
            suprimirDica = true // o painel já está na tela: nada de dica por cima
            mostrarAdicionar()
        }
        // Só em build de depuração: importa o link do extra, sem digitar no diálogo (o MIUI bloqueia toque por adb).
        intent.getStringExtra("extra_debug_link")?.takeIf { applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 }?.let {
            intent.removeExtra("extra_debug_link")
            importarDeLink(it)
        }
        if (appPrefs.onboardingDone && !appPrefs.voiceDownloadOnboardingDone && !ofertandoVozes) ofertarVozesUmaVez()
        // Quem já usava o app não vê as boas-vindas de novo: notificações desligadas → pergunta uma vez.
        val jaUsavaOApp = appPrefs.onboardingDone && appPrefs.voiceDownloadOnboardingDone && !ofertandoVozes
        if (jaUsavaOApp && !ReleaseNotesDialog.pendente(this)) {
            PermissoesDoApp.oferecerNotificacoesUmaVez(this, pedidoNotificacoes)
        }
        carregar() // a posição de leitura/progresso pode ter mudado no leitor
    }

    override fun onPause() {
        consultaAudioJob?.cancel()
        consultaAudioJob = null
        consultaAudioToken++
        val idAnterior = livroVerificandoAudioId
        livroVerificandoAudioId = null
        if (idAnterior != null) atualizarEstadoVerificacaoContinuar(idAnterior, false)
        super.onPause()
    }

    // ── Dados ────────────────────────────────────────────────────────────────

    private data class CargaBiblioteca(
        val lista: List<LivroBiblioteca>,
        val progressos: Map<String, Float?>,
        val audios: Map<String, Boolean>,
        val audioContinuar: Pair<String, EstadoAudioDoLivro>?,
    )

    private fun carregar() {
        cargaJob?.cancel() // uma carga nova substitui a anterior, que não pode sobrescrever o resultado
        cargaJob = lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                val lista = BibliotecaStore.listar(applicationContext)
                val prog = lista.associate { it.id to BibliotecaStore.progressoDe(applicationContext, it) }
                val audio = lista.associate { it.id to BibliotecaStore.temAudio(applicationContext, it) }
                val candidato = continuar(lista) { prog[it.id] }
                val audioDoContinuar = candidato?.let {
                    it.id to ResolutorAudioDoLivro.resolver(applicationContext, it)
                }
                CargaBiblioteca(lista, prog, audio, audioDoContinuar)
            }
            estante.atualizarColecoes(resultado.lista)
            todos = resultado.lista
            progressos = resultado.progressos
            audios = resultado.audios
            audioContinuar = resultado.audioContinuar
            aplicar()
        }
    }

    private fun caminhoDe(livro: LivroBiblioteca) = BibliotecaStore.arquivoDo(this, livro).absolutePath

    private fun aplicar() {
        val prog = progressos
        val audio = audios
        val filtrados = ordenar(
            filtrar(todos, aba, consulta, { prog[it.id] }, { audio[it.id] == true })
                .filter { estante.colecao == null || it.colecao == estante.colecao },
            ordem,
            prog
        )
        val itens = mutableListOf<ItemBiblioteca>()
        var idContinuar: String? = null
        caminhoContinuar = null
        mp3Continuar = null
        if (aba == AbaBiblioteca.TODOS && estante.colecao == null && consulta.isBlank()) {
            continuar(todos) { prog[it.id] }?.let {
                val caminho = caminhoDe(it)
                mp3Continuar = audioContinuar?.takeIf { par -> par.first == it.id }?.second?.caminhoDisponivel()
                val tocando = (guiadaAbertaDe(caminho) && GuidedPlaybackBridge.activeState.value?.isPlaying == true) ||
                    audiobookTocandoDe(mp3Continuar)
                retomada.preparar(caminho)
                itens += ItemBiblioteca.Continuar(
                    it, progressoAoVivo(caminho) ?: prog[it.id] ?: 0f, tocando,
                    retomada.detalhes(caminho, mp3Continuar != null),
                    verificandoAudio = it.id == livroVerificandoAudioId,
                )
                idContinuar = it.id
                caminhoContinuar = caminho
            }
        }
        // O livro do cartão "Continuar" não se repete logo abaixo, na grade (continua em "Lendo").
        filtrados.filter { it.id != idContinuar }
            .mapTo(itens) { ItemBiblioteca.Livro(it, prog[it.id], audio[it.id] == true) }
        adapter.submitList(itens)
        reavaliarIndicadorGuided() // o mini-player some quando o cartão já mostra o mesmo livro

        val vazio = itens.isEmpty()
        layoutVazio.visibility = if (vazio) View.VISIBLE else View.GONE
        recycler.visibility = if (vazio) View.GONE else View.VISIBLE
        val bibliotecaVazia = todos.isEmpty()
        tvVazioTitulo.setText(if (bibliotecaVazia) R.string.bib_vazio_titulo else R.string.bib_filtro_vazio)
        tvVazioTexto.visibility = if (bibliotecaVazia) View.VISIBLE else View.GONE
        val exemploPresente = todos.any { it.id == appPrefs.livroExemploId }
        btnExemplo.visibility = if (LivroDeExemploRegras.deveOferecer(todos.size, consulta.isNotBlank() || aba != AbaBiblioteca.TODOS, exemploPresente)) {
            View.VISIBLE
        } else View.GONE
        if (!suprimirDica) fab.post {
            CoachMark.mostrarProxima(this, com.jonjonesbr.audiobookgen.domain.TelaDica.BIBLIOTECA) { dica ->
                when (dica) {
                    com.jonjonesbr.audiobookgen.domain.Dica.BIB_ADICIONAR -> fab
                    com.jonjonesbr.audiobookgen.domain.Dica.BIB_TEMA -> findViewById<View>(R.id.btnTemaBib)
                    else -> null
                }
            }
        }
    }

    /**
     * Primeiro acesso ("Escolha seu livro"): aparece UMA vez. Quem já tem algum pacote de voz baixado (ou já passou por ela) não a vê.
     * A tela se marca como vista ao abrir, então qualquer saída (Continuar, Voltar, outra aba) conta.
     */
    private fun ofertarVozesUmaVez() {
        ofertandoVozes = true
        lifecycleScope.launch {
            val temVoz = withContext(Dispatchers.IO) {
                com.jonjonesbr.audiobookgen.util.VoiceCatalog.pacotesRegistrados()
                    .any { it.download != null && it.isPronto(applicationContext) }
            }
            if (temVoz) {
                appPrefs.voiceDownloadOnboardingDone = true
            } else {
                escolhaPrimeiroLivro.launch(Intent(this@MeusLivrosActivity, EscolhaPrimeiroLivroActivity::class.java))
            }
            ofertandoVozes = false
        }
    }

    /** Fase J: importa "Um Apólogo" (domínio público) e abre a tela do livro. */
    private fun abrirLivroDeExemplo() {
        btnExemplo.isEnabled = false
        lifecycleScope.launch {
            val livro = runCatching { com.jonjonesbr.audiobookgen.data.LivroDeExemplo.garantir(applicationContext) }.getOrNull()
            btnExemplo.isEnabled = true
            if (livro == null) {
                Toast.makeText(this@MeusLivrosActivity, R.string.bib_erro_abrir, Toast.LENGTH_SHORT).show()
                return@launch
            }
            abrirLivro(livro, continuarGuiada = false)
        }
    }

    // ── Abrir / ações por livro ──────────────────────────────────────────────

    override fun livroJaNaTela(caminho: String) = caminho.isNotEmpty() && caminho == caminhoContinuar

    /** O audiobook pronto [mp3] (de um livro) é o que está tocando no player. */
    private fun audiobookTocandoDe(mp3: String?): Boolean {
        val player = com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.value
        return player.isPlaying && player.caminho.isNotEmpty() && player.caminho == mp3
    }

    /**
     * Progresso do livro [caminho] enquanto ele toca: parágrafo atual da leitura guiada, ou posição no
     * audiobook pronto. Null quando nada dele está tocando (vale o progresso salvo).
     */
    private fun progressoAoVivo(caminho: String): Float? {
        val guiada = GuidedPlaybackBridge.activeState.value
        if (guiada != null && guiada.index >= 0 && guiadaAbertaDe(caminho)) {
            val total = appPrefs.totalParagrafosLeitura(caminho)
            if (total > 0) return (guiada.index.toFloat() / total).coerceIn(0f, 1f)
        }
        val player = com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.value
        if (mp3Continuar != null && player.caminho == mp3Continuar && player.duration > 0) {
            return (player.currentPosition.toFloat() / player.duration).coerceIn(0f, 1f)
        }
        return null
    }

    /** Só a porcentagem do cartão "Continuar" muda: troca o item, sem refazer a lista inteira. */
    private fun atualizarProgressoContinuar() {
        val caminho = caminhoContinuar ?: return
        val novo = progressoAoVivo(caminho) ?: return
        val lista = adapter.currentList
        val i = lista.indexOfFirst { it is ItemBiblioteca.Continuar }
        val cartao = lista.getOrNull(i) as? ItemBiblioteca.Continuar ?: return
        if (cartao.progresso == novo) return
        progressos = progressos + (cartao.livro.id to novo)
        val atualizado = cartao.copy(progresso = novo, detalhes = retomada.detalhes(caminho, mp3Continuar != null))
        adapter.submitList(lista.toMutableList().also { it[i] = atualizado })
    }

    private fun guiadaAbertaDe(caminho: String) =
        GuidedPlaybackBridge.activeState.value != null && GuidedPlaybackBridge.caminhoArquivo == caminho

    /**
     * Botão do cartão "Continuar": com a leitura guiada deste livro já aberta (em segundo plano), pausa ou retoma
     * ali mesmo; senão resolve o audiobook vinculado em IO e revalida o estado atual antes de agir.
     */
    private fun tocarContinuar(livro: LivroBiblioteca) {
        val manager = GuidedPlaybackBridge.manager
        if (manager != null && guiadaAbertaDe(caminhoDe(livro))) {
            val estado = manager.state.value
            if (estado.isPlaying) {
                GuidedPlaybackBridge.cancelarRetomadaAutomatica()
                manager.pause()
            } else {
                manager.resume()
                // Não retomou (sessão sem como continuar daqui): abre o leitor, que continua de onde parou.
                val depois = manager.state.value
                if (!depois.isPlaying && !depois.isLoading) abrirLivro(livro, continuarGuiada = true)
            }
            return
        }
        consultaAudioJob?.cancel()
        val token = ++consultaAudioToken
        val snapshot = SessaoAudioSnapshot(
            livroId = livro.id,
            guidedAtiva = GuidedPlaybackBridge.activeState.value != null,
            guidedCaminho = GuidedPlaybackBridge.caminhoArquivo,
            playerCaminho = com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.value.caminho,
        )
        livroVerificandoAudioId = livro.id
        atualizarEstadoVerificacaoContinuar(livro.id, true)
        consultaAudioJob = lifecycleScope.launch {
            try {
                val estadoAudio = ResolutorAudioDoLivro.resolver(applicationContext, livro)
                val playerAgora = com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.value.caminho
                val idContinuarAtual = continuar(todos) { progressos[it.id] }?.id
                val valido = DecisaoAcaoAudio.retornoAindaValido(
                    tokenSolicitado = token,
                    tokenAtual = consultaAudioToken,
                    emPrimeiroPlano = !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                    livroIdAtual = idContinuarAtual,
                    snapshotInicial = snapshot,
                    guidedAtivaAgora = GuidedPlaybackBridge.activeState.value != null,
                    guidedCaminhoAgora = GuidedPlaybackBridge.caminhoArquivo,
                    playerCaminhoAgora = playerAgora,
                )
                if (!valido) return@launch
                when (DecisaoAcaoAudio.decidirAcao(estadoAudio, playerAgora, permitirTogglePlayer = true)) {
                    AcaoAposResolucaoAudio.ALTERNAR_PLAY_PAUSE_PLAYER -> startService(
                        Intent(this@MeusLivrosActivity, com.jonjonesbr.audiobookgen.service.AudioPlayerService::class.java)
                            .setAction(com.jonjonesbr.audiobookgen.service.PlayerNotificationManager.ACTION_PLAY_PAUSE)
                    )
                    AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK -> {
                        val mp3 = estadoAudio.caminhoDisponivel() ?: return@launch
                        AcoesDoLivro.ouvirAudiobookPronto(this@MeusLivrosActivity, livro, mp3, abrirTexto = false)
                    }
                    AcaoAposResolucaoAudio.ABRIR_GUIADA -> abrirLivro(livro, continuarGuiada = true)
                    AcaoAposResolucaoAudio.OFERECER_ACESSO_INDISPONIVEL ->
                        mostrarDialogoAudioIndisponivel(livro, acessoPerdido = true)
                    AcaoAposResolucaoAudio.OFERECER_AUSENTE ->
                        mostrarDialogoAudioIndisponivel(livro, acessoPerdido = false)
                }
            } finally {
                if (token == consultaAudioToken) {
                    livroVerificandoAudioId = null
                    atualizarEstadoVerificacaoContinuar(livro.id, false)
                }
            }
        }
    }

    private fun atualizarEstadoVerificacaoContinuar(livroId: String, verificando: Boolean) {
        val lista = adapter.currentList
        val i = lista.indexOfFirst { it is ItemBiblioteca.Continuar && it.livro.id == livroId }
        val cartao = lista.getOrNull(i) as? ItemBiblioteca.Continuar ?: return
        if (cartao.verificandoAudio == verificando) return
        adapter.submitList(lista.toMutableList().also { it[i] = cartao.copy(verificandoAudio = verificando) })
    }

    private fun mostrarDialogoAudioIndisponivel(livro: LivroBiblioteca, acessoPerdido: Boolean) {
        AcoesDoLivro.mostrarDialogoAudioIndisponivel(
            activity = this,
            acessoPerdido = acessoPerdido,
            aoSelecionarNovamente = {
                livroParaRevincularAudio = livro
                seletorAudioRevincular.launch(arrayOf("audio/*"))
            },
            aoUsarGuiada = { abrirLivro(livro, continuarGuiada = true) },
        )
    }

    /** Botão de tocar do cartão "Continuar" → leitura guiada; toque num livro (ou no cartão) → tela do livro. */
    private fun abrirLivro(livro: LivroBiblioteca, continuarGuiada: Boolean) {
        if (continuarGuiada) {
            AcoesDoLivro.abrirNoLeitor(this, livro, continuar = true, comFade = true)
        } else {
            startActivity(
                Intent(this, LivroActivity::class.java).putExtra(LivroActivity.EXTRA_ID, livro.id),
                fadeAoAbrir()
            )
        }
    }

    /** Transição curta (fade) ao abrir o leitor ou a tela do livro; o Android já a zera se as animações estiverem desligadas. */
    private fun fadeAoAbrir(): Bundle =
        ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()

    private fun mostrarMenuDoLivro(ancora: View, livro: LivroBiblioteca) {
        PopupMenu(this, ancora).apply {
            menu.add(0, ACAO_LER, 0, R.string.bib_acao_ler)
            menu.add(0, ACAO_AUDIOBOOK, 1, R.string.bib_acao_audiobook)
            menu.add(0, ACAO_FILA, 2, R.string.gerar_fila)
            menu.add(0, ACAO_DETALHES, 3, R.string.bib_acao_detalhes)
            menu.add(0, ACAO_FAVORITO, 4, if (livro.favorito) R.string.bib_desfavoritar else R.string.bib_favoritar)
            menu.add(0, ACAO_COLECAO, menu.size(), R.string.bib_colecao)
            menu.add(0, ACAO_APAGAR, menu.size(), R.string.bib_acao_apagar)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    ACAO_LER -> AcoesDoLivro.abrirNoLeitor(this@MeusLivrosActivity, livro, continuar = false, comFade = true)
                    ACAO_AUDIOBOOK -> startActivity(
                        Intent(this@MeusLivrosActivity, LivroActivity::class.java)
                            .putExtra(LivroActivity.EXTRA_ID, livro.id)
                            .putExtra(LivroActivity.EXTRA_ABRIR_PAINEL_GERAR, true),
                        fadeAoAbrir()
                    )
                    ACAO_FILA -> AcoesDoLivro.adicionarAFila(this@MeusLivrosActivity, livro)
                    ACAO_DETALHES -> AcoesDoLivro.mostrarDetalhes(this@MeusLivrosActivity, livro)
                    ACAO_FAVORITO -> estante.alternarFavorito(livro)
                    ACAO_COLECAO -> estante.escolherColecao(livro)
                    ACAO_APAGAR -> AcoesDoLivro.confirmarApagar(this@MeusLivrosActivity, livro) { carregar() }
                }
                true
            }
        }.show()
    }

    // ── Busca, ordenação, espaço ─────────────────────────────────────────────

    private fun alternarBusca() {
        buscando = !buscando
        tvTitulo.visibility = if (buscando) View.GONE else View.VISIBLE
        etBusca.visibility = if (buscando) View.VISIBLE else View.GONE
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (buscando) {
            etBusca.requestFocus()
            imm.showSoftInput(etBusca, InputMethodManager.SHOW_IMPLICIT)
        } else {
            etBusca.setText("")
            imm.hideSoftInputFromWindow(etBusca.windowToken, 0)
        }
    }

    private fun escolherOrdem() {
        val opcoes = arrayOf(
            getString(R.string.bib_ord_recentes), getString(R.string.bib_ord_titulo),
            getString(R.string.bib_ord_autor), getString(R.string.bib_ord_progresso)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.bib_ordenar)
            .setSingleChoiceItems(opcoes, ordem.ordinal) { dialogo, qual ->
                ordem = OrdemBiblioteca.values()[qual]
                appPrefs.bibliotecaOrdem = ordem.name
                aplicar()
                dialogo.dismiss()
            }
            .exibir()
    }

    // ── Adicionar ────────────────────────────────────────────────────────────

    private fun mostrarAdicionar() {
        val folha = BottomSheetDialog(this)
        val conteudo = layoutInflater.inflate(R.layout.bottom_sheet_adicionar_livro, null)
        conteudo.findViewById<View>(R.id.optAdicionarAparelho).marcarComoBotao()
        conteudo.findViewById<View>(R.id.optAdicionarGratis).marcarComoBotao()
        conteudo.findViewById<View>(R.id.optAdicionarLink).marcarComoBotao()
        conteudo.findViewById<View>(R.id.optAdicionarPasta).marcarComoBotao()
        conteudo.findViewById<View>(R.id.optAdicionarAparelho).setOnClickListener {
            folha.dismiss()
            seletorArquivos.launch(TIPOS_MIME)
        }
        conteudo.findViewById<View>(R.id.optAdicionarGratis).setOnClickListener {
            folha.dismiss()
            buscaLivros.launch(Intent(this, BuscarLivrosActivity::class.java))
        }
        conteudo.findViewById<View>(R.id.optAdicionarLink).setOnClickListener {
            folha.dismiss()
            mostrarDialogoLink()
        }
        conteudo.findViewById<View>(R.id.optAdicionarPasta).setOnClickListener {
            folha.dismiss()
            seletorPasta.launch(null)
        }
        folha.setContentView(conteudo)
        folha.expandirEmPaisagem()
        folha.manterAcimaDaBarraDeNavegacao(conteudo)
        folha.show()
    }

    // ── Importar de um link (Fase P-E) ───────────────────────────────────────

    /** Link direto de um arquivo, com a declaração de que a pessoa tem o direito de usá-lo (a responsabilidade é dela). */
    private fun mostrarDialogoLink() {
        val vista = layoutInflater.inflate(R.layout.dialog_importar_link, null)
        val campo = vista.findViewById<android.widget.EditText>(R.id.etLinkLivro)
        val declaracao = vista.findViewById<android.widget.CheckBox>(R.id.cbLinkDireitos)
        val dialogo = AlertDialog.Builder(this)
            .setTitle(R.string.link_titulo)
            .setView(vista)
            .setPositiveButton(R.string.link_baixar, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialogo.setOnShowListener {
            val baixar = dialogo.getButton(AlertDialog.BUTTON_POSITIVE)
            baixar.isEnabled = false
            val atualizar = { baixar.isEnabled = declaracao.isChecked && campo.text.isNotBlank() }
            declaracao.setOnCheckedChangeListener { _, _ -> atualizar() }
            campo.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = atualizar()
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            baixar.setOnClickListener {
                dialogo.dismiss()
                importarDeLink(campo.text.toString())
            }
        }
        dialogos.mostrar(dialogo)
    }

    private fun importarDeLink(entrada: String) {
        val url = com.jonjonesbr.audiobookgen.domain.LinkDeLivro.normalizar(entrada).getOrElse {
            mostrarErroDeLink(it)
            return
        }
        progresso.visibility = View.VISIBLE
        Toast.makeText(this, R.string.link_baixando, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val baixado = com.jonjonesbr.audiobookgen.data.LinkDownloader.baixar(applicationContext, url) { _, _ -> }
                val livro = try {
                    BibliotecaStore.importarArquivo(applicationContext, baixado.arquivo, baixado.nome, OrigemLivro.ARQUIVO, null)
                } finally {
                    baixado.arquivo.delete()
                }
                carregar()
                abrirLivro(livro, continuarGuiada = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                mostrarErroDeLink(e)
            } finally {
                progresso.visibility = View.GONE
            }
        }
    }

    private fun mostrarErroDeLink(erro: Throwable) {
        val motivo = (erro as? com.jonjonesbr.audiobookgen.domain.LinkException)?.motivo
        val mensagem = when (motivo) {
            com.jonjonesbr.audiobookgen.domain.MotivoLink.VAZIO, com.jonjonesbr.audiobookgen.domain.MotivoLink.INVALIDO -> getString(R.string.link_erro_invalido)
            com.jonjonesbr.audiobookgen.domain.MotivoLink.INSEGURO -> getString(R.string.link_erro_http)
            com.jonjonesbr.audiobookgen.domain.MotivoLink.PAGINA_WEB -> getString(R.string.link_erro_pagina)
            com.jonjonesbr.audiobookgen.domain.MotivoLink.FORMATO -> getString(R.string.link_erro_formato)
            com.jonjonesbr.audiobookgen.domain.MotivoLink.GRANDE -> getString(R.string.link_erro_grande)
            else -> {
                Log.w("MeusLivrosActivity", "Falha de rede ao processar link", erro)
                getString(R.string.link_erro_rede, getString(mensagemDeErro(erro)))
            }
        }
        AlertDialog.Builder(this).setMessage(mensagem).setPositiveButton(android.R.string.ok, null).exibir()
    }

    /** Pares (uri, nome conhecido ou null → pergunta ao provedor). Copia para a biblioteca, em 2º plano. */
    @Suppress("TooGenericExceptionCaught")
    private fun importar(itens: List<Pair<Uri, String?>>) {
        progresso.visibility = View.VISIBLE
        Toast.makeText(this, R.string.bib_importando, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            var ok = 0
            var falhas = 0
            withContext(Dispatchers.IO) {
                for ((uri, nomeConhecido) in itens) {
                    try {
                        val nome = nomeConhecido ?: DocumentRepository(this@MeusLivrosActivity).extrairMetadadosArquivo(uri).nome
                        BibliotecaStore.importarDeUri(applicationContext, uri, nome)
                        ok++
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        falhas++
                    }
                }
            }
            progresso.visibility = View.GONE
            val texto = getString(R.string.bib_importados, ok) +
                if (falhas > 0) "\n" + getString(R.string.bib_importados_falha, falhas) else ""
            Toast.makeText(this@MeusLivrosActivity, texto, Toast.LENGTH_LONG).show()
            carregar()
        }
    }

    private fun importarPasta(arvore: Uri) {
        lifecycleScope.launch {
            val arquivos = withContext(Dispatchers.IO) { listarDaPasta(arvore) }
            if (arquivos.isEmpty()) {
                Toast.makeText(this@MeusLivrosActivity, R.string.bib_nenhum_suportado, Toast.LENGTH_LONG).show()
            } else {
                importar(arquivos)
            }
        }
    }

    /** Arquivos de formato suportado direto na pasta (sem subpastas, como na importação em lote da fila). */
    private fun listarDaPasta(arvore: Uri): List<Pair<Uri, String?>> {
        val filhos = DocumentsContract.buildChildDocumentsUriUsingTree(arvore, DocumentsContract.getTreeDocumentId(arvore))
        val saida = mutableListOf<Pair<Uri, String?>>()
        contentResolver.query(
            filhos,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val nome = cursor.getString(1) ?: continue
                if (ehFormatoSuportado(nome)) {
                    saida += DocumentsContract.buildDocumentUriUsingTree(arvore, cursor.getString(0)) to nome
                }
            }
        }
        return saida
    }

    private companion object {
        const val ESTADO_AVISO_COFRE = "estado_aviso_cofre"
        const val POR_MIL = 1000L
        const val ACAO_FAVORITO = 6
        const val ACAO_COLECAO = 7
        const val ACAO_LER = 1
        const val ACAO_AUDIOBOOK = 2
        const val ACAO_FILA = 5
        const val ACAO_DETALHES = 3
        const val ACAO_APAGAR = 4
        const val LARGURA_COLUNA_DP = 120f
        const val COLUNAS_MIN = 3
        const val COLUNAS_MAX = 8
        val TIPOS_MIME = arrayOf(
            "application/epub+zip", "application/pdf", "text/plain", "text/markdown",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword", "application/x-mobipocket-ebook",
            // Muitos provedores não sabem o MIME de .doc/.mobi e reportam este genérico.
            "application/octet-stream"
        )
    }
}
