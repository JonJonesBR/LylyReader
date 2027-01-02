package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.CopiaExportadaStore
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.domain.AudiobookLibraryUseCase
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.domain.CapaEmbutida
import com.jonjonesbr.audiobookgen.domain.DocumentExportUseCase
import com.jonjonesbr.audiobookgen.domain.ImportedFileNamePolicy
import com.jonjonesbr.audiobookgen.domain.DURACAO_MAX_PARTE_PADRAO_MIN
import com.jonjonesbr.audiobookgen.domain.ModoDivisao
import com.jonjonesbr.audiobookgen.domain.OpcoesVideo
import com.jonjonesbr.audiobookgen.domain.ResolucaoVideo
import com.jonjonesbr.audiobookgen.domain.ResumoBibliotecaRegras
import com.jonjonesbr.audiobookgen.domain.termosDaBusca
import com.jonjonesbr.audiobookgen.util.dpToPx
import com.jonjonesbr.audiobookgen.util.ChaveDoPlayer
import com.jonjonesbr.audiobookgen.util.mensagemDeErro
import com.jonjonesbr.audiobookgen.util.indicesDoAudiobookNoPlayer
import com.jonjonesbr.audiobookgen.util.mostrarErro
import com.jonjonesbr.audiobookgen.util.limitarLarguraEmTelaAmpla
import com.jonjonesbr.audiobookgen.service.ChapterMarksStore
import com.jonjonesbr.audiobookgen.service.ConclusoesDeAudiobook
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.service.EstadoVideoExport
import com.jonjonesbr.audiobookgen.service.PedidoVideo
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore
import com.jonjonesbr.audiobookgen.service.VideoExportBridge
import com.jonjonesbr.audiobookgen.service.VideoExportService
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.app.RecoverableSecurityException
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.Spinner
import android.widget.Button
import android.widget.ProgressBar
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.addTextChangedListener
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.Date

class LibraryActivity : BasePlayerActivity() {

    private val dialogos = DialogosAbertos(this)
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NOME = "nome"
        private const val TAG = "LibraryActivity"
        private const val COMPLETED_THRESHOLD = 95
        private const val PCT_TOTAL = 100
        private const val MS_PER_SECOND = 1000L
        private const val SECONDS_PER_MINUTE = 60L
        private const val DIALOG_PADDING_DP = 24
        private const val DIALOG_PADDING_TOP_DP = 20
        private const val DIALOG_TEXT_MARGIN_BOTTOM_DP = 16
        private const val DIALOG_TEXT_SIZE_SP = 15f
        private const val PROGRESS_MAX = 100
        private const val MIN_PARTE_VIDEO_MIN = 10
        private const val MAX_PARTE_VIDEO_MIN = 11 * 60 + 59
        private const val BATERIA_BAIXA_PCT = 20
        private const val SECONDS_PER_HOUR = 3600L
        // Capa da lista: a view tem 64dp; 200px cobre até 3x de densidade.
        private const val LADO_CAPA_LISTA_PX = 200
        private const val SORT_MODE_DATE = 0
        private const val SORT_MODE_NAME = 1
        private const val SORT_MODE_PROGRESS = 2
        private const val MENU_IMPORTAR = 1
        private const val MENU_CONVERSOES = 2
    }

    private lateinit var recyclerView: RecyclerView
    private lateinit var layoutVazio: LinearLayout
    private lateinit var tvTitulo: TextView
    private lateinit var etBusca: EditText
    private lateinit var btnBuscar: ImageButton
    private lateinit var btnOrdenar: ImageButton
    private lateinit var tvResumo: TextView
    private var progressBarLibrary: ProgressBar? = null

    private var sortMode = SORT_MODE_DATE
    private var buscando = false
    private var filtroBusca = ""
    private val audiobooks = mutableListOf<AudiobookItem>()
    private lateinit var adapter: AudiobookAdapter
    private var cargaAudiobooksJob: Job? = null
    private var copiasOrfasLimpas = false

    // "Abrir arquivo de áudio" morava solto na tela inicial e só tocava o arquivo sem
    // guardá-lo em lugar nenhum — movido pra cá e agora importa (copia) pra biblioteca de
    // verdade, igual a um audiobook gerado pelo app.
    private val importarAudio =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) importarArquivosDeAudio(uris)
        }

    // Sem essa permissão o MediaStore só devolve arquivos que o app "possui" no momento —
    // pedida aqui (não só no onboarding) porque instalações já existentes, atualizando pra
    // essa versão, nunca passam pelo onboarding de novo.
    // A mesma das boas-vindas: no Android 8 e 9 é a de gravação, que também salva em Downloads.
    private val permissaoMidia = PermissoesDoApp.permissaoAudios

    private var exclusaoPendente: AudiobookItem? = null

    // Android 11+ (e 10 via RecoverableSecurityException): o sistema pergunta ao usuário e,
    // se ele permitir, apaga o arquivo por nós; no Android 10 a permissão concedida exige
    // repetir a exclusão.
    private val confirmarExclusaoNoSistema =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { resultado ->
            val item = exclusaoPendente ?: return@registerForActivityResult
            exclusaoPendente = null
            if (resultado.resultCode != RESULT_OK) return@registerForActivityResult
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) aoExcluir(item) else deletar(item)
        }

    private val solicitarPermissaoMidia =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { carregarAudiobooks() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        configurarMiniPlayerBotoes()
        NavegacaoPrincipal.configurar(this, AbaPrincipal.AUDIOBOOKS)
        observarExportacaoVideo()

        recyclerView = findViewById(R.id.recyclerViewLibrary)
        layoutVazio = findViewById(R.id.layoutVazio)
        recyclerView.limitarLarguraEmTelaAmpla(840)
        layoutVazio.limitarLarguraEmTelaAmpla(840)
        tvResumo = findViewById(R.id.tvResumoLibrary)
        tvResumo.limitarLarguraEmTelaAmpla(840)
        tvTitulo = findViewById(R.id.tvTituloLibrary)
        etBusca = findViewById(R.id.etBuscaLibrary)
        // Sem salvar o estado: se a Activity for recriada (girar a tela), o campo volta fechado e vazio,
        // em vez de restaurar o texto e filtrar a lista sem nenhum campo visível.
        etBusca.isSaveEnabled = false
        btnBuscar = findViewById(R.id.btnBuscarLibrary)
        btnOrdenar = findViewById(R.id.btnOrdenarLibrary)
        progressBarLibrary = findViewById<ProgressBar?>(R.id.progressBarLibrary)

        findViewById<ImageButton>(R.id.btnVoltarLibrary).setOnClickListener { finish() }
        CartaoGerandoAgora.vincular(this)
        findViewById<ImageButton>(R.id.btnAjudaLibrary)
            .setOnClickListener { HelpActivity.start(this, HelpTopico.BIBLIOTECA) }
        btnBuscar.setOnClickListener { alternarBusca() }
        findViewById<ImageButton>(R.id.btnFecharBuscaLibrary).setOnClickListener {
            if (etBusca.text.isNotEmpty()) etBusca.setText("") else alternarBusca()
        }
        btnOrdenar.setOnClickListener { escolherOrdem() }
        findViewById<ImageButton>(R.id.btnMaisLibrary).setOnClickListener { mostrarMenuMais(it) }
        findViewById<Button>(R.id.btnImportarVazio).setOnClickListener { importarAudio.launch(arrayOf("audio/*")) }
        // Audiobook nasce de um livro: o vazio leva à Biblioteca, onde se escolhe o livro e se gera.
        findViewById<Button>(R.id.btnEscolherLivroVazio).setOnClickListener {
            startActivity(
                Intent(this, MeusLivrosActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        findViewById<Button>(R.id.btnPermissaoVazio).setOnClickListener {
            // Re-pede a permissão de mídia (mesmo launcher usado no primeiro acesso); ao
            // conceder, o callback recarrega a lista e o vazio com hint some.
            solicitarPermissaoMidia.launch(permissaoMidia)
        }

        adapter = AudiobookAdapter(
            onOuvir = { item -> abrirNoPlayer(item) },
            onCompartilhar = { item -> compartilhar(item) },
            onDeletar = { item -> confirmarDelecao(item) },
            onExportarVideo = { item -> confirmarExportarVideo(item) },
            onDetalhes = { item -> mostrarDetalhes(item) }
        )
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
        observarPlayer()

        configurarCapas()

        etBusca.addTextChangedListener { texto ->
            filtroBusca = texto?.toString()?.trim().orEmpty()
            aplicarOrdenacao()
        }

        onBackPressedDispatcher.addCallback(this, voltarFechaBusca)
    }

    // Voltar com a busca aberta só fecha a busca; ligado só enquanto ela está aberta (alternarBusca),
    // sem ele o Voltar segue o caminho normal da aba raiz.
    private val voltarFechaBusca = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = alternarBusca()
    }

    /**
     * Botão do item que está tocando vira pausar, e a porcentagem ouvida acompanha o player. Com o serviço
     * ligado, a fonte é o estado dele ([aoMudarEstadoDoPlayer]), a mesma do mini-player (P2). A holder, que o
     * serviço atualiza só em alguns pontos, fica de reserva para o tempo em que o serviço não está ligado.
     */
    private fun observarPlayer() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.collect { st ->
                    if (playerService == null) aplicarNoCartoes(st)
                }
            }
        }
    }

    override fun aoMudarEstadoDoPlayer(ps: PlayerState) {
        aplicarNoCartoes(ps)
    }

    private fun aplicarNoCartoes(st: PlayerState) {
        val pct = if (st.duration > 0) {
            (st.currentPosition.toLong() * PCT_TOTAL / st.duration).toInt().coerceIn(0, PCT_TOTAL)
        } else null
        adapter.atualizarPlayer(chaveDoPlayer(st.caminho), st.isPlaying, pct)
    }

    /**
     * O cartão [item] é o que o player toca? Casa com a lista que a tela mostra (a do adaptador), para que um
     * nome repetido só valha quando há um único cartão com ele (ver indicesDoAudiobookNoPlayer).
     */
    private fun ehOAudiobookDoPlayer(item: AudiobookItem, caminho: String): Boolean {
        val lista = adapter.currentList
        val posicao = lista.indexOf(item)
        val identidades = lista.map { it.identidade }
        return posicao >= 0 && posicao in indicesDoAudiobookNoPlayer(chaveDoPlayer(caminho), identidades)
    }

    /** Chave do player para o áudio [caminho] (vazio = nada tocando), com a cópia exportada e a pasta interna. */
    private fun chaveDoPlayer(caminho: String): ChaveDoPlayer = ChaveDoPlayer(
        chave = caminho.ifEmpty { null },
        copiaExportada = if (caminho.isEmpty()) null else CopiaExportadaStore.exportadaDe(this, caminho),
        pastaInterna = filesDir.absolutePath
    )

    override fun onDestroy() {
        dialogoVideo?.dialog?.dismiss()
        dialogoVideo = null
        super.onDestroy()
    }

    override fun abaPrincipal() = AbaPrincipal.AUDIOBOOKS

    override fun onResume() {
        super.onResume()
        // Abrir a aba Audiobooks zera o selo de concluídos não vistos (a barra some com ele nesta tela).
        ConclusoesDeAudiobook.marcarVistos(this)
        NavegacaoPrincipal.configurar(this, AbaPrincipal.AUDIOBOOKS) // volta de outra tela: realça de novo a aba certa
        // Recarrega a cada vez que a tela volta a ficar visível (não só na criação): a pasta
        // padrão é pública (Downloads), então arquivos podem sumir por fora do app (ex.:
        // limpeza automática do sistema/OEM) ou surgir de uma conversão feita nesse meio-tempo.
        carregarAudiobooks()
    }

    private val nomesDasOrdens = intArrayOf(
        R.string.lib_ordem_recentes, R.string.lib_ordem_nome, R.string.ordenar_nao_concluidos_primeiro
    )

    /** Ícone de ordenar: mostra as três ordens de uma vez, com a atual marcada. */
    private fun escolherOrdem() {
        AlertDialog.Builder(this)
            .setTitle(R.string.bib_ordenar)
            .setSingleChoiceItems(nomesDasOrdens.map { getString(it) }.toTypedArray(), sortMode) { dialogo, qual ->
                sortMode = qual
                aplicarOrdenacao()
                dialogo.dismiss()
            }
            .exibir()
    }

    /**
     * ⋮: importar um arquivo de áudio que já está no aparelho e abrir as conversões (fila).
     * Sem nenhum audiobook, a importação já está na tela vazia, então o menu leva só às conversões.
     */
    private fun mostrarMenuMais(ancora: View) {
        android.widget.PopupMenu(this, ancora).apply {
            if (audiobooks.isNotEmpty()) menu.add(0, MENU_IMPORTAR, 0, R.string.lib_importar_audio_curto)
            menu.add(0, MENU_CONVERSOES, 1, R.string.bib_menu_conversoes)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    MENU_IMPORTAR -> importarAudio.launch(arrayOf("audio/*"))
                    MENU_CONVERSOES -> startActivity(Intent(this@LibraryActivity, ConversoesActivity::class.java))
                }
                true
            }
        }.show()
    }

    /** Lupa: abre o campo de busca no lugar do título, com o teclado (como na Biblioteca). */
    private fun alternarBusca() {
        buscando = !buscando
        voltarFechaBusca.isEnabled = buscando
        tvTitulo.visibility = if (buscando) View.GONE else View.VISIBLE
        etBusca.visibility = if (buscando) View.VISIBLE else View.GONE
        atualizarBotoesBusca()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (buscando) {
            etBusca.requestFocus()
            imm.showSoftInput(etBusca, InputMethodManager.SHOW_IMPLICIT)
        } else {
            etBusca.setText("") // o TextWatcher limpa o filtro e refaz a lista
            imm.hideSoftInputFromWindow(etBusca.windowToken, 0)
        }
    }

    private fun atualizarBotoesBusca() {
        val normais = if (buscando) View.GONE else View.VISIBLE
        val comAudiobooks = if (!buscando && audiobooks.isNotEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnAjudaLibrary).visibility = normais
        findViewById<View>(R.id.btnMaisLibrary).visibility = normais
        btnBuscar.visibility = comAudiobooks
        btnOrdenar.visibility = comAudiobooks
        findViewById<View>(R.id.btnFecharBuscaLibrary).visibility = if (buscando) View.VISIBLE else View.GONE
    }

    /**
     * Capa embutida no MP3 (etiqueta APIC), lida em segundo plano. Sem ela, a capa tipográfica do item
     * já está na tela (placeholder do adapter). A checagem da tag evita pôr a capa de um item em outro.
     * A capa lida fica no cache mesmo se a view já foi reaproveitada; só a view é checada pela tag.
     */
    private fun configurarCapas() {
        adapter.onBindCover = { item, imageView ->
            val chave = item.chaveDaCapa
            lifecycleScope.launch {
                val resultado = AudiobookLibraryUseCase.lerCapaEmbutida(
                    this@LibraryActivity, item.uri, LADO_CAPA_LISTA_PX
                )
                when (resultado) {
                    is CapaEmbutida.Encontrada -> {
                        adapter.cacheCover(chave, resultado.bitmap)
                        if (imageView.tag == chave) {
                            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                            imageView.setImageBitmap(resultado.bitmap)
                        }
                    }
                    is CapaEmbutida.Ausente -> adapter.marcarSemCapaEmbutida(chave)
                    is CapaEmbutida.Falha -> Unit
                }
            }
        }
    }

    private fun carregarAudiobooks() {
        // Cancela uma carga anterior ainda em andamento: onResume() roda de novo toda vez que
        // o dialogo de permissao do sistema fecha (pedido pelo botao do estado vazio), o que
        // podia empilhar duas corrotinas concorrentes — cada uma fazendo seu proprio
        // clear()+addAll() em momentos diferentes, duplicando os itens da lista.
        cargaAudiobooksJob?.cancel()
        // Só mostra o indicador central na primeira carga: nos retornos em onResume mantém
        // a lista visível e aplica o diff suavemente quando a atualização termina.
        if (audiobooks.isEmpty()) {
            progressBarLibrary?.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
            layoutVazio.visibility = View.GONE
        }

        cargaAudiobooksJob = lifecycleScope.launch {
            val loaded = AudiobookLibraryUseCase.listar(this@LibraryActivity)
            progressBarLibrary?.visibility = View.GONE
            audiobooks.clear()
            audiobooks.addAll(loaded)
            aplicarOrdenacao()
        }
        if (!copiasOrfasLimpas) {
            copiasOrfasLimpas = true
            limparCopiasOrfas()
        }
    }

    /** Apaga do registro das cópias as ligações cujo arquivo interno já sumiu (fora da thread principal). */
    private fun limparCopiasOrfas() {
        lifecycleScope.launch(Dispatchers.IO) { CopiaExportadaStore.limparOrfas(applicationContext) }
    }

    /** Copia cada [uris] (arquivo de áudio externo) pra pasta de destino configurada (mesma
     * usada pelas conversões — SAF ou Downloads), como um audiobook novo na biblioteca. */
    private fun importarArquivosDeAudio(uris: List<Uri>) {
        Toast.makeText(this, R.string.toast_importando_audio, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val pastaDestino = AppPrefs(this@LibraryActivity).pastaDestino?.let { Uri.parse(it) }
            val exportUseCase = DocumentExportUseCase(this@LibraryActivity)
            val documentRepository = DocumentRepository(this@LibraryActivity)
            var importados = 0
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    if (importarUmArquivoDeAudio(uri, pastaDestino, exportUseCase, documentRepository)) importados++
                }
            }
            if (importados > 0) {
                val msg = resources.getQuantityString(R.plurals.toast_audios_importados_qtd, importados, importados)
                Toast.makeText(this@LibraryActivity, msg, Toast.LENGTH_SHORT).show()
                carregarAudiobooks()
            }
        }
    }

    private suspend fun importarUmArquivoDeAudio(
        uri: Uri,
        pastaDestino: Uri?,
        exportUseCase: DocumentExportUseCase,
        documentRepository: DocumentRepository
    ): Boolean {
        val nome = documentRepository.extrairMetadadosArquivo(uri).nome
        val nomeSeguro = ImportedFileNamePolicy.safeCacheName(
            nome, uri.lastPathSegment ?: "audio", contentResolver.getType(uri)
        )
        val arquivoLocal = File(cacheDir, nomeSeguro)
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                arquivoLocal.outputStream().use { output -> input.copyTo(output) }
            } ?: return false
            exportUseCase.exportar(arquivoLocal, pastaDestino).isSuccess
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao importar $nome: ${e.message}")
            false
        } finally {
            arquivoLocal.delete()
        }
    }

    private fun aplicarOrdenacao() {
        // Sem audiobook nenhum, a busca se fecha e busca/ordenar somem: ficam só o aviso e as ações.
        val semNenhum = audiobooks.isEmpty()
        if (semNenhum && buscando) alternarBusca()
        val visivelComAudiobooks = if (semNenhum) View.GONE else View.VISIBLE
        atualizarBotoesBusca()
        tvResumo.visibility = visivelComAudiobooks
        if (!semNenhum) atualizarResumo()

        val termos = termosDaBusca(filtroBusca)
        val filtrado = if (termos.isEmpty()) audiobooks
            else audiobooks.filter { it.chaveDeBusca.corresponde(termos) }
        val ordenado = when (sortMode) {
            SORT_MODE_NAME -> filtrado.sortedBy { it.nome.lowercase() }
            SORT_MODE_DATE -> filtrado.sortedByDescending { it.dataAdicionado }
            SORT_MODE_PROGRESS -> filtrado.sortedWith(
                compareBy<AudiobookItem> { it.progressoPct >= COMPLETED_THRESHOLD }
                    .thenByDescending { it.dataAdicionado }
            )
            else -> filtrado
        }
        adapter.submitList(ordenado.toList())

        val vazio = ordenado.isEmpty()
        layoutVazio.visibility    = if (vazio) View.VISIBLE else View.GONE
        recyclerView.visibility   = if (vazio) View.GONE    else View.VISIBLE
        if (vazio) mostrarVazio(semNenhum)
    }

    /** Resumo da biblioteca inteira (não muda com a busca): "12 audiobooks · 48h 0min · 3 ouvidos até o fim". */
    private fun atualizarResumo() {
        val resumo = ResumoBibliotecaRegras.calcular(
            audiobooks, { it.duracaoMs }, { it.progressoPct }, COMPLETED_THRESHOLD
        )
        val partes = mutableListOf(
            resources.getQuantityString(R.plurals.lib_resumo_qtd, resumo.total, resumo.total),
            formatarDuracao(resumo.duracaoMs)
        )
        if (resumo.mostrarConcluidos) {
            partes += resources.getQuantityString(
                R.plurals.lib_resumo_ouvidos, resumo.concluidos, resumo.concluidos
            )
        }
        tvResumo.text = partes.joinToString(" · ")
    }

    /** Aviso do vazio: sem permissão de mídia, sem nenhum audiobook (com as ações) ou busca sem resultado. */
    private fun mostrarVazio(semNenhum: Boolean) {
        val tvMsgVazio    = findViewById<TextView>(R.id.tvMsgVazio)
        val tvSubMsgVazio = findViewById<TextView>(R.id.tvSubMsgVazio)
        val btnPermissao  = findViewById<Button>(R.id.btnPermissaoVazio)
        // Gap P2 (confirmado em device): com READ_MEDIA_AUDIO negada, a query do MediaStore
        // lança SecurityException engolida → biblioteca vazia SEM explicar o motivo. Aqui a
        // mensagem vira um hint de permissão com ação, em vez do vazio genérico.
        val bibliotecaVaziaDeVerdade = filtroBusca.isBlank() || audiobooks.isEmpty()
        if (bibliotecaVaziaDeVerdade && !temPermissaoMidia()) {
            tvMsgVazio.setText(R.string.library_perm_necessaria)
            tvSubMsgVazio.visibility = View.GONE
            btnPermissao.visibility  = View.VISIBLE
            mostrarAcoesDoVazio(false)
        } else {
            // Distingue "biblioteca vazia" de "busca sem resultados".
            tvMsgVazio.setText(
                if (filtroBusca.isNotBlank() && audiobooks.isNotEmpty())
                    R.string.library_search_no_results
                else R.string.msg_nenhum_audiobook
            )
            tvSubMsgVazio.visibility = if (semNenhum) View.VISIBLE else View.GONE
            btnPermissao.visibility  = View.GONE
            mostrarAcoesDoVazio(semNenhum)
        }
    }

    private fun mostrarAcoesDoVazio(mostrar: Boolean) {
        val v = if (mostrar) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnEscolherLivroVazio).visibility = v
        findViewById<View>(R.id.btnImportarVazio).visibility = v
    }

    private fun temPermissaoMidia(): Boolean =
        ContextCompat.checkSelfPermission(this, permissaoMidia) == PackageManager.PERMISSION_GRANTED

    private fun abrirNoPlayer(item: AudiobookItem) {
        // Aberta como aba (ninguém espera resultado): toca aqui mesmo; o mini-player aparece na base.
        if (callingActivity == null) {
            // Já é o que está no player (mesma regra do cartão, P2): pausa/retoma, em vez de recomeçar o arquivo.
            val estado = playerService?.state?.value ?: com.jonjonesbr.audiobookgen.util.PlayerStateHolder.state.value
            if (ehOAudiobookDoPlayer(item, estado.caminho)) {
                startService(
                    Intent(this, com.jonjonesbr.audiobookgen.service.AudioPlayerService::class.java)
                        .setAction(com.jonjonesbr.audiobookgen.service.PlayerNotificationManager.ACTION_PLAY_PAUSE)
                )
                return
            }
            val intent = Intent(this, com.jonjonesbr.audiobookgen.service.AudioPlayerService::class.java).apply {
                action = com.jonjonesbr.audiobookgen.service.AudioPlayerService.ACTION_INICIAR
                putExtra(com.jonjonesbr.audiobookgen.service.AudioPlayerService.EXTRA_CAMINHO, item.uri.toString())
                putExtra(com.jonjonesbr.audiobookgen.service.AudioPlayerService.EXTRA_NOME, item.nome)
            }
            ouvirComPrevia(dialogos, item.uri.toString()) { posicao ->
                posicao?.let { intent.putExtra(AudioPlayerService.EXTRA_POSICAO_MS, it) }
                ContextCompat.startForegroundService(this, intent)
            }
            return
        }
        val intent = Intent().apply {
            putExtra(EXTRA_URI, item.uri.toString())
            putExtra(EXTRA_NOME, item.nome)
        }
        setResult(RESULT_OK, intent)
        finish()
    }

    private fun compartilhar(item: AudiobookItem) {
        val shareUri = try {
            if (item.caminho != null) {
                FileProvider.getUriForFile(this, "${packageName}.fileprovider", File(item.caminho))
            } else {
                item.uri
            }
        } catch (_: Exception) { item.uri }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = com.jonjonesbr.audiobookgen.domain.mimeParaCompartilhar(
                this@LibraryActivity, shareUri, item.caminho?.let { File(it) },
            )
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_audiobook_chooser)))
    }

    private fun confirmarDelecao(item: AudiobookItem) {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_delete_audiobook_title)
            .setMessage(getString(R.string.dialog_delete_audiobook_message, item.nome))
            .setPositiveButton(R.string.dialog_delete_audiobook_confirm) { _, _ -> deletar(item) }
            .setNegativeButton(R.string.btn_cancelar, null)
            .exibir()
    }

    private fun deletar(item: AudiobookItem) {
        try {
            val deleted = when {
                item.caminho != null -> File(item.caminho).delete()
                DocumentsContract.isDocumentUri(this, item.uri) ->
                    DocumentsContract.deleteDocument(contentResolver, item.uri)
                else -> contentResolver.delete(item.uri, null, null) > 0
            }
            if (deleted) aoExcluir(item) else mostrarErro(R.string.toast_audiobook_delete_failed)
        } catch (e: SecurityException) {
            // Arquivo da pasta Downloads que o MediaStore não atribui a este app (gerado antes de
            // uma reinstalação, ou por outro app): o Android só deixa apagar com a confirmação do
            // usuário, num diálogo do próprio sistema.
            if (!pedirExclusaoAoSistema(item, e)) {
                Log.e(TAG, "Sem permissão para excluir: ${e.message}")
                mostrarErro(R.string.toast_audiobook_delete_failed)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao deletar: ${e.message}", e)
            mostrarErro(getString(R.string.toast_audiobook_delete_error, getString(mensagemDeErro(e))))
        }
    }

    /** Abre o diálogo do sistema para apagar um arquivo de outro dono; false se não houver como. */
    private fun pedirExclusaoAoSistema(item: AudiobookItem, e: SecurityException): Boolean {
        val pedido = when {
            item.uri.authority != MediaStore.AUTHORITY -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                MediaStore.createDeleteRequest(contentResolver, listOf(item.uri)).intentSender
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException ->
                e.userAction.actionIntent.intentSender
            else -> null
        } ?: return false
        exclusaoPendente = item
        confirmarExclusaoNoSistema.launch(IntentSenderRequest.Builder(pedido).build())
        return true
    }

    private fun aoExcluir(item: AudiobookItem) {
        val chave = item.uri.toString()
        PlaybackProgressStore.clear(this, chave)
        ChapterMarksStore.remover(this, chave)
        com.jonjonesbr.audiobookgen.data.SincroniaAudioStore.remover(this, item.caminho ?: chave)
        com.jonjonesbr.audiobookgen.service.TimbreAudiobookStore.remover(this, chave)
        GuidedBookPrefsStore.remover(this, chave)
        LinkedBookStore.removerPorMp3(this, chave)
        audiobooks.removeAll { it.uri == item.uri }
        aplicarOrdenacao()
        limparCopiasOrfas()
        Toast.makeText(this, getString(R.string.toast_audiobook_deleted, item.nome), Toast.LENGTH_SHORT).show()
    }

    // ── Exportar como vídeo (MP4) — experimental, sem ffmpeg (MediaCodec/MediaMuxer) ─────

    private fun confirmarExportarVideo(item: AudiobookItem) {
        val resolucoes = ResolucaoVideo.values()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dpToPx(DIALOG_PADDING_DP), dpToPx(DIALOG_PADDING_TOP_DP),
                dpToPx(DIALOG_PADDING_DP), dpToPx(DIALOG_PADDING_DP)
            )
        }
        fun rotulo(res: Int) = TextView(this).apply {
            setText(res)
            textSize = DIALOG_TEXT_SIZE_SP
            setPadding(0, dpToPx(DIALOG_TEXT_MARGIN_BOTTOM_DP), 0, 0)
        }
        val mensagem = TextView(this).apply {
            text = getString(R.string.dialog_export_video_message) +
                if (bateriaBaixaSemCarregar()) "\n\n" + getString(R.string.video_aviso_bateria) else ""
            textSize = DIALOG_TEXT_SIZE_SP
        }
        val spinnerResolucao = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@LibraryActivity, android.R.layout.simple_spinner_dropdown_item,
                resolucoes.map { "${it.altura}p" }
            )
            setSelection(resolucoes.indexOf(ResolucaoVideo.P240))
        }
        val campoDuracao = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(DURACAO_MAX_PARTE_PADRAO_MIN.toString())
        }
        val modos = ModoDivisao.values()
        val spinnerModo = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@LibraryActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.video_modo_maximo), getString(R.string.video_modo_iguais))
            )
        }
        container.addView(mensagem)
        container.addView(rotulo(R.string.video_opt_resolucao))
        container.addView(spinnerResolucao)
        container.addView(rotulo(R.string.video_opt_duracao_max))
        container.addView(campoDuracao)
        container.addView(rotulo(R.string.video_opt_modo))
        container.addView(spinnerModo)
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_export_video_title)
            .setView(container)
            .setPositiveButton(R.string.dialog_export_video_confirm) { _, _ ->
                val minutos = campoDuracao.text.toString().toIntOrNull()
                    ?.coerceIn(MIN_PARTE_VIDEO_MIN, MAX_PARTE_VIDEO_MIN) ?: DURACAO_MAX_PARTE_PADRAO_MIN
                val opcoes = OpcoesVideo(
                    resolucao = resolucoes[spinnerResolucao.selectedItemPosition],
                    duracaoMaxParteMin = minutos,
                    modo = modos[spinnerModo.selectedItemPosition]
                )
                exportarComoVideo(item, opcoes)
            }
            .setNegativeButton(R.string.btn_cancelar, null)
            .exibir()
    }

    private data class DialogoProgressoVideo(val dialog: AlertDialog, val texto: TextView, val barra: ProgressBar)

    private var dialogoVideo: DialogoProgressoVideo? = null

    private fun exportarComoVideo(item: AudiobookItem, opcoes: OpcoesVideo) {
        if (VideoExportBridge.state.value?.terminou == false) return // já há uma exportação em andamento
        VideoExportBridge.pedido = PedidoVideo(item.uri, item.caminho, item.nome, item.duracaoMs, opcoes)
        VideoExportBridge.state.value = EstadoVideoExport(item.nome)
        VideoExportService.start(this)
    }

    /** Mostra o andamento da exportação (que roda no serviço) enquanto a tela está visível. */
    private fun observarExportacaoVideo() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                VideoExportBridge.state.collect { estado ->
                    when {
                        estado == null -> fecharDialogoVideo()
                        estado.terminou -> {
                            fecharDialogoVideo()
                            mostrarResultadoExportacaoVideo(estado)
                            VideoExportBridge.state.value = null
                        }
                        else -> atualizarDialogoVideo(estado)
                    }
                }
            }
        }
    }

    private fun atualizarDialogoVideo(estado: EstadoVideoExport) {
        val dialogo = dialogoVideo ?: criarDialogoProgressoVideo().also {
            dialogoVideo = it
            dialogos.mostrar(it.dialog)
        }
        dialogo.barra.progress = estado.pct
        dialogo.texto.text = getString(R.string.status_exportando_video_parte, estado.parte, estado.pct)
    }

    private fun fecharDialogoVideo() {
        dialogoVideo?.dialog?.dismiss()
        dialogoVideo = null
    }

    private fun mostrarResultadoExportacaoVideo(estado: EstadoVideoExport) {
        val partes = estado.partesExportadas
        when {
            partes == 1 -> Toast.makeText(this, R.string.toast_video_exportado, Toast.LENGTH_LONG).show()
            partes != null -> Toast.makeText(
                this, resources.getQuantityString(R.plurals.toast_video_exportado_partes_qtd, partes, partes), Toast.LENGTH_LONG
            ).show()
            estado.cancelado -> Toast.makeText(this, R.string.toast_video_cancelado, Toast.LENGTH_SHORT).show()
            else -> mostrarErro(getString(R.string.toast_erro_exportar_video, estado.erro.orEmpty()))
        }
    }

    private fun criarDialogoProgressoVideo(): DialogoProgressoVideo {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dpToPx(DIALOG_PADDING_DP), dpToPx(DIALOG_PADDING_TOP_DP),
                dpToPx(DIALOG_PADDING_DP), dpToPx(DIALOG_PADDING_DP)
            )
        }
        val texto = TextView(this).apply {
            text = getString(R.string.status_exportando_video, 0)
            textSize = DIALOG_TEXT_SIZE_SP
            setPadding(0, 0, 0, dpToPx(DIALOG_TEXT_MARGIN_BOTTOM_DP))
        }
        val barra = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = PROGRESS_MAX
            progress = 0
        }
        container.addView(texto)
        container.addView(barra)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_downloading_title)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(R.string.btn_cancelar) { _, _ -> VideoExportBridge.cancelar?.invoke() }
            .create()
        return DialogoProgressoVideo(dialog, texto, barra)
    }

    private fun bateriaBaixaSemCarregar(): Boolean {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val nivel = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return nivel in 1..BATERIA_BAIXA_PCT && !bm.isCharging
    }

    /** ⋮ > Detalhes: o que o cartão não mostra (autor, tamanho, pasta e nome do arquivo). */
    private fun mostrarDetalhes(item: AudiobookItem) {
        val linhas = buildList {
            item.autor?.let { add("${getString(R.string.bib_det_autor)}: $it") }
            val duracao = if (item.duracaoMs > 0) {
                com.jonjonesbr.audiobookgen.util.formatarDuracao(item.duracaoMs)
            } else {
                "\u2014"
            }
            add("${getString(R.string.lib_det_duracao)}: $duracao")
            add(
                "${getString(R.string.bib_det_adicionado)}: " +
                    DateFormat.getMediumDateFormat(this@LibraryActivity).format(Date(item.dataAdicionado))
            )
            add(
                "${getString(R.string.bib_det_tamanho)}: " +
                    Formatter.formatShortFileSize(this@LibraryActivity, item.tamanhoBytes)
            )
            add("${getString(R.string.lib_det_pasta)}: ${item.localizacao}")
            item.nomeArquivo?.let { add("${getString(R.string.lib_det_arquivo)}: $it") }
        }
        AlertDialog.Builder(this)
            .setTitle(item.nome)
            .setMessage(linhas.joinToString("\n"))
            .setPositiveButton(android.R.string.ok, null)
            .exibir()
    }

    private fun formatarDuracao(ms: Long): String {
        val totalSeg = ms / MS_PER_SECOND
        val horas = totalSeg / SECONDS_PER_HOUR
        val minutos = (totalSeg % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        return when {
            horas > 0 -> getString(R.string.stats_tempo_horas_minutos, horas, minutos)
            minutos > 0 -> getString(R.string.stats_tempo_minutos, minutos)
            else -> getString(R.string.stats_tempo_segundos, totalSeg)
        }
    }
}
