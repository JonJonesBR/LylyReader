package com.jonjonesbr.audiobookgen.ui

import kotlin.time.Duration.Companion.minutes
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.domain.pedidoDaAmostra
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.EstadoAudioDoLivro
import com.jonjonesbr.audiobookgen.data.ResolutorAudioDoLivro
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.EstimativaDeGeracao
import com.jonjonesbr.audiobookgen.domain.tamanhoEstimadoMb
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.domain.contarPalavras
import com.jonjonesbr.audiobookgen.domain.estimarDuracaoDoAudio
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.posicaoDoRitmo
import com.jonjonesbr.audiobookgen.domain.ritmoDaPosicao
import com.jonjonesbr.audiobookgen.util.aplicarSnapVelocidade
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import com.jonjonesbr.audiobookgen.util.marcarComoBotao
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.abrirExpandida
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tela do livro: capa, ação principal (Ouvir), leitura guiada e só ler, gerar audiobook, a voz DESTE livro e atalhos
 * para capítulos, personagens, pronúncia e timbre. A voz escolhida aqui (inclusive uma clonada) vale só para este
 * livro (`GuidedBookPrefsStore`).
 */
class LivroActivity : BasePlayerActivity() {

    private val audiobookViewModel: AudiobookViewModel by viewModels()
    private val appPrefs by lazy { AppPrefs(this) }
    private var livro: LivroBiblioteca? = null
    private var consultaAudioJob: Job? = null
    private var consultaAudioToken: Long = 0L
    private var livroParaRevincularAudio: LivroBiblioteca? = null
    private val seletorAudioRevincular =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val alvo = livroParaRevincularAudio
            livroParaRevincularAudio = null
            if (uri != null && alvo != null) {
                lifecycleScope.launch {
                    vincularAudioSelecionado(this@LivroActivity, alvo, uri)
                    if (!isFinishing && !isDestroyed) {
                        val estado = ResolutorAudioDoLivro.resolver(applicationContext, alvo)
                        if (livro?.id == alvo.id) mostrar(alvo, estado)
                    }
                }
            }
        }

    private val cloneVoiceFlow = CloneVoiceFlow(this, aoCriarVoz = ::aoCriarVozDoLivro)

    private val seletorDeVoz = VoiceSelectionDelegate(
        activity = this,
        onVoiceSelected = ::aoEscolherVoz,
        onVoicePreview = ::ouvirAmostra,
        onVoiceStop = { audiobookViewModel.pararPreview() },
        obterVozAtualId = { vozDoLivro().first },
        onCloneVoiceRequested = { cloneVoiceFlow.iniciar() }
    ).paraLivro { caminho() }

    private val previaDoInicio: PreviaDoInicioController by lazy { PreviaDoInicioController(this, audiobookViewModel) }
    private var pedidoDoPainel: (() -> PedidoDePreviaDoInicio)? = null
    private val elencoController by lazy {
        LivroElencoController(this, appPrefs, ::vozDoLivro) {
            previaDoInicio.invalidar()
            pedidoDoPainel?.invoke() ?: pedidoDePrevia(null, "padrao")
        }
    }
    private val avisoDeEspaco = AvisoDeEspaco(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_livro)
        configurarMiniPlayerBotoes()
        findViewById<ImageButton>(R.id.btnVoltarLivro).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnMaisLivro).setOnClickListener { mostrarMenu(it) }
        findViewById<View>(R.id.btnTrocarVozLivro).setOnClickListener { seletorDeVoz.abrirSeletorVozes() }
        findViewById<View>(R.id.linhaTimbreLivro).marcarComoBotao()
        findViewById<View>(R.id.linhaCapitulosLivro).marcarComoBotao()
        findViewById<View>(R.id.linhaPersonagensLivro).marcarComoBotao()
        findViewById<View>(R.id.linhaPronunciaLivro).marcarComoBotao()
        findViewById<View>(R.id.linhaTimbreLivro).setOnClickListener { TimbreDialog.show(this, appPrefs) }
    }

    override fun onResume() {
        super.onResume()
        avisoDeEspaco.reavaliar() // o usuário pode ter liberado espaço nos Ajustes
        // Recarrega sempre: o progresso e o vínculo com o audiobook mudam no leitor / na conversão.
        val id = intent.getStringExtra(EXTRA_ID)
        lifecycleScope.launch {
            val encontrado = id?.let { BibliotecaStore.porId(applicationContext, it) }
            if (encontrado == null) {
                finish()
            } else {
                medicoes = withContext(Dispatchers.IO) {
                    EstimativaDeGeracao.lerDoArquivo(File(filesDir, EstimativaDeGeracao.ARQUIVO))
                }
                val estadoAudio = ResolutorAudioDoLivro.resolver(applicationContext, encontrado)
                if (isFinishing || isDestroyed) return@launch
                livro = encontrado
                mostrar(encontrado, estadoAudio)
                // O próximo passo provável é ler: adianta a extração do texto para o leitor abrir rápido.
                com.jonjonesbr.audiobookgen.domain.PreparoDoLeitor.preparar(this@LivroActivity, caminho())
                // Atalho de quem quer cair direto no painel de conversão (ex.: validação por adb).
                if (intent.getBooleanExtra(EXTRA_ABRIR_PAINEL_GERAR, false)) {
                    intent.removeExtra(EXTRA_ABRIR_PAINEL_GERAR)
                    mostrarPainelGerar(encontrado, fecharAoSair = intent.getBooleanExtra(EXTRA_SO_PAINEL, false))
                } else {
                    findViewById<View>(R.id.btnLivroGerarAudiobook).post {
                        CoachMark.mostrarProxima(this@LivroActivity, com.jonjonesbr.audiobookgen.domain.TelaDica.LIVRO) { dica ->
                            when (dica) {
                                com.jonjonesbr.audiobookgen.domain.Dica.LIVRO_GERAR -> findViewById<View>(R.id.btnLivroGerarAudiobook)
                                com.jonjonesbr.audiobookgen.domain.Dica.LIVRO_VOZ -> findViewById<View>(R.id.btnTrocarVozLivro)
                                else -> null
                            }
                        }
                    }
                }
            }
        }
    }

    private fun mostrar(l: LivroBiblioteca, estadoAudio: EstadoAudioDoLivro) {
        val capaView = findViewById<CapaView>(R.id.ivLivroCapaGrande)
        capaView.tag = l.id
        val serifa = runCatching { ResourcesCompat.getFont(this, R.font.literata) }.getOrNull()
        capaView.setImageDrawable(CapaTipografica(l.titulo, l.autor, l.id, serifa))
        BibliotecaStore.capaDo(this, l)?.let { arquivo ->
            lifecycleScope.launch {
                val imagem = CapasDaBiblioteca.carregar(arquivo) ?: return@launch
                if (capaView.tag == l.id) capaView.setImageDrawable(BitmapDrawable(resources, imagem))
            }
        }
        findViewById<TextView>(R.id.tvLivroTituloGrande).text = l.titulo
        findViewById<TextView>(R.id.tvLivroAutorGrande).apply {
            text = l.autor.orEmpty()
            visibility = if (l.autor.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        val origem = when (l.origem) {
            OrigemLivro.ARQUIVO -> R.string.bib_origem_arquivo
            OrigemLivro.GUTENBERG -> R.string.bib_origem_gutenberg
            OrigemLivro.WIKISOURCE -> R.string.bib_origem_wikisource
            OrigemLivro.ARCHIVE -> R.string.bib_origem_archive
        }
        findViewById<TextView>(R.id.tvLivroMeta).text =
            "${l.formato.uppercase()} · ${Formatter.formatShortFileSize(this, l.tamanhoBytes)} · ${getString(origem)}"

        val progresso = BibliotecaStore.progressoDe(this, l)
        val barra = findViewById<ProgressBar>(R.id.pbLivroProgresso)
        val pct = findViewById<TextView>(R.id.tvLivroProgresso)
        val iniciado = progresso != null && progresso > 0f
        barra.visibility = if (iniciado) View.VISIBLE else View.GONE
        pct.visibility = if (iniciado) View.VISIBLE else View.GONE
        if (iniciado) {
            barra.progress = (progresso!! * BARRA_MAX).toInt()
            pct.text = getString(R.string.bib_progresso, (progresso * 100).toInt())
        }

        configurarBotoesAudio(l, iniciado, estadoAudio)
        findViewById<Button>(R.id.btnLivroLerSemAudio).setOnClickListener {
            AcoesDoLivro.abrirNoLeitor(this, l, continuar = false, somenteLeitura = true)
        }
        findViewById<Button>(R.id.btnLivroGerarAudiobook).setOnClickListener { mostrarPainelGerar(l) }

        mostrarVoz()
        findViewById<View>(R.id.linhaCapitulosLivro).setOnClickListener {
            AcoesDoLivro.abrirNoLeitor(this, l, continuar = false, acaoInicial = ReaderActivity.ACAO_INICIAL_CAPITULOS)
        }
        findViewById<View>(R.id.linhaPersonagensLivro).setOnClickListener {
            elencoController.abrir(l, caminho())
        }
        findViewById<View>(R.id.linhaPronunciaLivro).setOnClickListener {
            AcoesDoLivro.abrirNoLeitor(this, l, continuar = false, acaoInicial = ReaderActivity.ACAO_INICIAL_PRONUNCIA)
        }
    }

    private fun configurarBotoesAudio(l: LivroBiblioteca, iniciado: Boolean, estadoAudio: EstadoAudioDoLivro) {
        val principal = findViewById<Button>(R.id.btnLivroContinuar)
        val leituraGuiada = findViewById<Button>(R.id.btnLivroLeituraGuiada)
        val temVinculo = estadoAudio != EstadoAudioDoLivro.SemVinculo
        // "Ouvir": com audiobook vinculado, resolve em IO ao tocar (sem bloquear a UI nem sintetizar sozinho);
        // sem vínculo, abre a leitura guiada, que retoma de onde parou se o livro já foi iniciado.
        principal.setText(if (iniciado && !temVinculo) R.string.livro_continuar_ouvindo else R.string.livro_ouvir)
        principal.isEnabled = true
        principal.setOnClickListener { aoClicarOuvir(l, principal) }
        // Com audiobook vinculado, a leitura guiada é a forma explícita de ouvir com outra voz.
        // Sem vínculo, seria igual ao "Ouvir": fica oculta.
        leituraGuiada.visibility = if (temVinculo) View.VISIBLE else View.GONE
        leituraGuiada.setOnClickListener { AcoesDoLivro.abrirNoLeitor(this, l, continuar = true) }
    }

    override fun onPause() {
        consultaAudioJob?.cancel()
        consultaAudioJob = null
        consultaAudioToken++
        findViewById<Button>(R.id.btnLivroContinuar)?.isEnabled = true
        super.onPause()
    }

    private fun aoClicarOuvir(l: LivroBiblioteca, botao: Button) {
        consultaAudioJob?.cancel()
        val token = ++consultaAudioToken
        val inicial = snapshotSessaoAudioAtual(l.id)
        botao.isEnabled = false
        consultaAudioJob = lifecycleScope.launch {
            try {
                val estadoAudio = ResolutorAudioDoLivro.resolver(applicationContext, l)
                val atual = snapshotSessaoAudioAtual(livro?.id)
                val emPrimeiroPlano = !isFinishing && !isDestroyed &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                val valido = DecisaoAcaoAudio.retornoAindaValido(
                    token, consultaAudioToken, emPrimeiroPlano, inicial, atual
                )
                if (!valido) return@launch
                when (DecisaoAcaoAudio.decidirAcao(estadoAudio, atual.playerCaminho, permitirTogglePlayer = false)) {
                    AcaoAposResolucaoAudio.ALTERNAR_PLAY_PAUSE_PLAYER,
                    AcaoAposResolucaoAudio.INICIAR_AUDIOBOOK -> {
                        val mp3 = estadoAudio.caminhoDisponivel() ?: return@launch
                        AcoesDoLivro.ouvirAudiobookPronto(this@LivroActivity, l, mp3, abrirTexto = true)
                    }
                    AcaoAposResolucaoAudio.ABRIR_GUIADA ->
                        AcoesDoLivro.abrirNoLeitor(this@LivroActivity, l, continuar = true)
                    AcaoAposResolucaoAudio.OFERECER_ACESSO_INDISPONIVEL ->
                        exibirAudioIndisponivel(l, acessoPerdido = true)
                    AcaoAposResolucaoAudio.OFERECER_AUSENTE ->
                        exibirAudioIndisponivel(l, acessoPerdido = false)
                }
            } finally {
                if (token == consultaAudioToken) {
                    botao.isEnabled = true
                }
            }
        }
    }

    private fun exibirAudioIndisponivel(l: LivroBiblioteca, acessoPerdido: Boolean) {
        mostrarDialogoAudioIndisponivel(
            activity = this,
            acessoPerdido = acessoPerdido,
            aoSelecionarNovamente = {
                livroParaRevincularAudio = l
                seletorAudioRevincular.launch(arrayOf("audio/*"))
            },
            aoUsarGuiada = { AcoesDoLivro.abrirNoLeitor(this, l, continuar = true) },
        )
    }

    // ── Painel "Gerar audiobook" ─────────────────────────────────────────────

    private var painelVozNome: TextView? = null
    private var painelVozDetalhe: TextView? = null
    private var painelPasta: TextView? = null
    private var painelTempo: TextView? = null
    /** Medidas do texto completo do livro: a extração é cara, então calcula uma vez e reaproveita. */
    private data class TamanhoDoLivro(val caminho: String, val totalChars: Int, val capitulos: Int, val palavras: Int)
    private var medicoes = EstimativaDeGeracao(emptyMap())
    private var tamanhoDoLivro: TamanhoDoLivro? = null
    private var calculandoTotalChars = false
    private var painelLivroInteiro: TextView? = null
    /** Ritmo (%) do painel, base da duração da linha "O livro inteiro será convertido". */
    private var ritmoDoPainel = AppPrefs.RITMO_DEFAULT

    private val seletorPasta = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        com.jonjonesbr.audiobookgen.data.DocumentRepository(this).processarPastaSaf(uri) // guarda a permissão da pasta
        appPrefs.pastaDestino = uri.toString()
        atualizarRotuloPasta()
    }

    private fun atualizarRotuloPasta() {
        val salva = appPrefs.pastaDestino
        painelPasta?.text = if (salva.isNullOrBlank()) {
            getString(R.string.gerar_pasta_padrao)
        } else {
            runCatching {
                com.jonjonesbr.audiobookgen.data.DocumentRepository(this).processarPastaSaf(android.net.Uri.parse(salva)).nome
            }.getOrNull() ?: getString(R.string.gerar_pasta_padrao)
        }
    }

    private val estilosDeNarracao = listOf("padrao", "terror", "acao", "scifi", "drama", "comedia")

    private fun rotuloDoEstilo(id: String): String = when (id) {
        "terror" -> getString(R.string.style_horror)
        "acao" -> getString(R.string.style_action)
        "scifi" -> getString(R.string.style_scifi)
        "drama" -> getString(R.string.style_drama)
        "comedia" -> getString(R.string.style_comedy)
        else -> getString(R.string.style_standard)
    }

    /** Com [fecharAoSair] (aberto do leitor só para o painel), fechar o painel fecha a tela e volta ao leitor. */
    private fun mostrarPainelGerar(l: LivroBiblioteca, fecharAoSair: Boolean = false) {
        val folha = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val vista = layoutInflater.inflate(R.layout.bottom_sheet_gerar_audiobook, null)
        folha.setContentView(vista)
        folha.abrirExpandida()
        folha.manterAcimaDaBarraDeNavegacao(vista)
        vista.findViewById<TextView>(R.id.tvGerarLivro).text = l.titulo
        elencoController.ligarNoPainelGerar(vista, l, caminho())
        painelVozNome = vista.findViewById(R.id.tvGerarVozNome)
        painelVozDetalhe = vista.findViewById(R.id.tvGerarVozDetalhe)
        painelTempo = vista.findViewById(R.id.tvGerarTempo)
        painelLivroInteiro = vista.findViewById(R.id.tvGerarLivroInteiro)
        avisoDeEspaco.ligar(vista)
        ritmoDoPainel = ritmoDaPosicao(posicaoDoRitmo(appPrefs.ritmo))
        atualizarPainelVoz()
        painelPasta = vista.findViewById(R.id.tvGerarPasta)
        atualizarRotuloPasta()
        folha.setOnDismissListener { aoFecharPainel(fecharAoSair) }

        val seek = vista.findViewById<android.widget.SeekBar>(R.id.seekGerarRitmo)
        val rotulo = vista.findViewById<TextView>(R.id.tvGerarRitmo)
        seek.progress = posicaoDoRitmo(appPrefs.ritmo)
        rotulo.text = "${ritmoDaPosicao(seek.progress)}%"
        ViewCompat.setStateDescription(seek, rotulo.text)
        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                rotulo.text = "${ritmoDaPosicao(progress)}%"
                ViewCompat.setStateDescription(sb, rotulo.text)
                ritmoDoPainel = ritmoDaPosicao(progress)
                previaDoInicio.invalidar()
                atualizarLivroInteiro()
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar) = Unit
            override fun onStopTrackingTouch(sb: android.widget.SeekBar) {
                // Trava perto dos presets curados (0,75x–2,0x), como no controle da tela de conversão.
                val travado = (aplicarSnapVelocidade(ritmoDaPosicao(sb.progress) / PCT_POR_MULTIPLICADOR) * PCT_POR_MULTIPLICADOR).toInt()
                sb.progress = posicaoDoRitmo(travado)
                rotulo.text = "${ritmoDaPosicao(sb.progress)}%"
                ViewCompat.setStateDescription(sb, rotulo.text)
                ritmoDoPainel = ritmoDaPosicao(sb.progress)
                atualizarLivroInteiro()
            }
        })

        // Opções avançadas: pasta de saída e, só com Gemini, o estilo de narração.
        val avancadas = vista.findViewById<View>(R.id.layoutGerarAvancadas)
        vista.findViewById<View>(R.id.btnGerarAvancadas).setOnClickListener {
            avancadas.visibility = if (avancadas.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        vista.findViewById<View>(R.id.btnGerarPasta).setOnClickListener { seletorPasta.launch(null) }
        val (vozAtual, motorAtual) = vozDoLivro()
        val spinnerEstilo = vista.findViewById<android.widget.Spinner>(R.id.spinnerGerarEstilo)
        spinnerEstilo.adapter = android.widget.ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, estilosDeNarracao.map { rotuloDoEstilo(it) }
        )
        val usaEstilo = VoiceCatalog.effectiveEngine(vozAtual, motorAtual) == "gemini"
        vista.findViewById<View>(R.id.layoutGerarEstilo).visibility = if (usaEstilo) View.VISIBLE else View.GONE
        fun estiloEscolhido(): String? = if (usaEstilo) estilosDeNarracao[spinnerEstilo.selectedItemPosition] else null

        ligarPreviaDoInicio(vista) { ritmoDaPosicao(seek.progress) to (estiloEscolhido() ?: "padrao") }
        vista.findViewById<View>(R.id.btnGerarConferir).setOnClickListener {
            previaDoInicio.invalidar()
            val pedido = pedidoDePrevia(ritmoDaPosicao(seek.progress), estiloEscolhido() ?: "padrao")
            ConferirTrocasDialog(this, pedido).mostrar()
        }
        vista.findViewById<View>(R.id.btnGerarAgora).setOnClickListener {
            val ritmo = ritmoDaPosicao(seek.progress)
            appPrefs.ritmo = ritmo
            val (voz, motor) = vozDoLivro()
            folha.dismiss()
            AcoesDoLivro.gerarAudiobookDireto(this, l, OpcoesConversao(voz = voz, motor = motor, ritmo = ritmo, estilo = estiloEscolhido()))
        }
        vista.findViewById<View>(R.id.btnGerarFila).setOnClickListener {
            appPrefs.ritmo = ritmoDaPosicao(seek.progress)
            folha.dismiss()
            AcoesDoLivro.adicionarAFila(this, l)
        }
        folha.show()
    }

    /** Trocar voz e "Ouvir trecho do início"; [ritmoEEstilo] lê o painel no momento do clique, como a geração. */
    private fun ligarPreviaDoInicio(vista: View, ritmoEEstilo: () -> Pair<Int, String>) {
        vista.findViewById<View>(R.id.btnGerarTrocarVoz).setOnClickListener {
            previaDoInicio.invalidar()
            seletorDeVoz.abrirSeletorVozes()
        }
        val pedido = {
            val (ritmo, estilo) = ritmoEEstilo()
            pedidoDePrevia(ritmo, estilo)
        }
        pedidoDoPainel = pedido
        previaDoInicio.ligar(vista, pedido)
    }

    private fun pedidoDePrevia(ritmo: Int?, estilo: String): PedidoDePreviaDoInicio {
        val (voz, motor) = vozDoLivro()
        val ajustes = audiobookViewModel.ajustesDoLivro(caminho(), voz, motor, ritmo)
        val motorEfetivo = VoiceCatalog.effectiveEngine(ajustes.voz, ajustes.motor)
        return PedidoDePreviaDoInicio(caminho(), ajustes.voz, motorEfetivo, ajustes.ritmo, estilo)
    }

    private fun aoFecharPainel(fecharTela: Boolean) {
        pedidoDoPainel = null
        previaDoInicio.invalidar()
        painelVozNome = null; painelVozDetalhe = null; painelPasta = null; painelTempo = null
        painelLivroInteiro = null
        avisoDeEspaco.desligar()
        if (fecharTela) finish()
    }

    private fun atualizarPainelVoz() {
        previaDoInicio.invalidar()
        val (vozId, motor) = vozDoLivro()
        val opcao = VoiceCatalog.findAny(vozId)
        painelVozNome?.text = opcao?.name ?: vozId
        painelVozDetalhe?.text = detalheDaVoz(vozId, motor, opcao?.language)
        atualizarTempoEstimado()
    }

    /**
     * Linha "Tempo estimado" do painel: usa a velocidade medida neste aparelho (`velocidade_motores.json`)
     * ou o valor de referência, marcado como aproximado. Some quando não há como estimar (nuvem sem medição).
     */
    private fun atualizarTempoEstimado() {
        atualizarLivroInteiro()
        val linha = painelTempo ?: return
        val caminhoLivro = caminho()
        val (voz, motorDoLivro) = vozDoLivro()
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motorDoLivro)
        val motor = EstimativaDeGeracao.motorDaVoz(voz, ehGemini = motorEfetivo == "gemini")
        val total = tamanhoDoLivro?.takeIf { it.caminho == caminhoLivro }?.totalChars
        if (total == null) {
            if (caminhoLivro.isBlank()) { linha.visibility = View.GONE; return }
            linha.visibility = View.VISIBLE
            linha.text = getString(R.string.gerar_tempo_calculando)
            if (!calculandoTotalChars) {
                calculandoTotalChars = true
                lifecycleScope.launch {
                    val resultado = ExtractTextUseCase(this@LivroActivity).invoke(caminhoLivro)
                    calculandoTotalChars = false
                    if (resultado is ExtractionResult.Success) {
                        val textoCompleto = resultado.texto
                        val palavras = withContext(Dispatchers.Default) {
                            contarPalavras(textoCompleto.paragrafos.map { it.texto })
                        }
                        tamanhoDoLivro = TamanhoDoLivro(
                            caminhoLivro, textoCompleto.totalChars, textoCompleto.capitulos.size, palavras
                        )
                        atualizarTempoEstimado()
                    } else {
                        painelTempo?.visibility = View.GONE
                    }
                }
            }
            return
        }
        val estimativa = motor?.let {
            medicoes.estimativa(total, it)
        }
        val frase = estimativa?.let {
            val tempo = rotuloDeTempo(it.duracao)
            getString(
                if (it.aproximada) R.string.gerar_tempo_estimado_aprox else R.string.gerar_tempo_estimado,
                tempo
            )
        }
        val aviso = avisoDeGeracao(motor, motorEfetivo, total, estimativa?.duracao)
        val texto = listOfNotNull(frase, aviso).joinToString("\n")
        if (texto.isEmpty()) {
            linha.visibility = View.GONE
        } else {
            linha.text = texto
            linha.visibility = View.VISIBLE
        }
    }

    /** Duração por extenso no painel ("2 horas e 5 minutos"), com os plurais do app. */
    private fun rotuloDeTempo(duracao: kotlin.time.Duration): String = EstimativaDeGeracao.formatar(
        duracao,
        rotuloHoras = { h -> resources.getQuantityString(R.plurals.tempo_horas, h, h) },
        rotuloMinutos = { m -> resources.getQuantityString(R.plurals.tempo_minutos, m, m) },
        juntar = { a, b -> getString(R.string.tempo_juntar, a, b) }
    )

    /**
     * Linha "O livro inteiro será convertido": a geração desta tela converte o arquivo todo. Mostra os capítulos
     * (só quando há mais de um) e a duração aproximada do áudio no ritmo do painel.
     * Some enquanto o texto não foi lido.
     */
    private fun atualizarLivroInteiro() {
        val linha = painelLivroInteiro ?: return
        val tamanho = tamanhoDoLivro?.takeIf { it.caminho == caminho() }
        if (tamanho == null) {
            linha.visibility = View.GONE
            return
        }
        val duracao = estimarDuracaoDoAudio(tamanho.palavras, ritmoDoPainel)
        val resumo = if (duracao < 1.minutes) {
            if (tamanho.capitulos > 1) {
                val qtd = tamanho.capitulos
                val capitulos = resources.getQuantityString(R.plurals.gerar_livro_capitulos, qtd, qtd)
                getString(R.string.gerar_livro_inteiro_menos_de_1_min_com_capitulos, capitulos)
            } else {
                getString(R.string.gerar_livro_inteiro_menos_de_1_min_sem_capitulos)
            }
        } else {
            val tempo = rotuloDeTempo(duracao)
            if (tamanho.capitulos > 1) {
                val qtd = tamanho.capitulos
                val capitulos = resources.getQuantityString(R.plurals.gerar_livro_capitulos, qtd, qtd)
                getString(R.string.gerar_livro_inteiro_com_capitulos, capitulos, tempo)
            } else {
                getString(R.string.gerar_livro_inteiro_sem_capitulos, tempo)
            }
        }
        linha.text = resumo + "\n" + resumoDaSaida(duracao)
        linha.visibility = View.VISIBLE
        val (voz, salvo) = vozDoLivro()
        avisoDeEspaco.mostrar(duracao, voz, VoiceCatalog.effectiveEngine(voz, salvo))
    }

    private fun resumoDaSaida(duracao: kotlin.time.Duration): String {
        val (voz, salvo) = vozDoLivro()
        val motor = VoiceCatalog.effectiveEngine(voz, salvo)
        val conexao = when {
            motor == "android" -> R.string.saida_android
            NetworkStatus.engineRequiresNetwork(motor) -> R.string.saida_online
            else -> R.string.saida_offline
        }
        return getString(R.string.saida_audio, tamanhoEstimadoMb(duracao, motor), getString(conexao))
    }

    private fun avisoDeGeracao(
        motor: String?,
        motorEfetivo: String,
        totalChars: Int,
        duracao: kotlin.time.Duration?,
    ): String? = when {
        duracao != null && EstimativaDeGeracao.deveAvisarLento(motor, duracao) ->
            getString(R.string.gerar_tempo_aviso_lento)
        NetworkStatus.engineRequiresNetwork(motorEfetivo) && NetworkStatus.isMetered(this) -> {
            val consumoMb = EstimativaDeGeracao.estimarConsumoEdgeMb(totalChars, motor)
            if (consumoMb != null) {
                getString(R.string.gerar_aviso_dados_moveis_edge, consumoMb)
            } else {
                getString(R.string.gerar_aviso_dados_moveis)
            }
        }
        else -> null
    }

    // ── Voz deste livro ──────────────────────────────────────────────────────

    private fun caminho(): String = livro?.let { BibliotecaStore.arquivoDo(this, it).absolutePath }.orEmpty()

    /** Voz e motor deste livro: o perfil salvo nele ou, na falta, a escolha global. */
    private fun vozDoLivro(): Pair<String, String> {
        GuidedBookPrefsStore.load(this, caminho())?.let { return it.voz to it.motor }
        val motor = appPrefs.motorTts
        val voz = VoiceCatalog.vozCompativelComMotor(appPrefs.vozSelecionada, motor)
            ?: VoiceCatalog.defaultFor(motor).id
        return voz to motor
    }

    private fun mostrarVoz() {
        val (vozId, motor) = vozDoLivro()
        val opcao = VoiceCatalog.findAny(vozId)
        findViewById<TextView>(R.id.tvLivroVozNome).text = opcao?.name ?: vozId
        findViewById<TextView>(R.id.tvLivroVozDetalhe).text = detalheDaVoz(vozId, motor, opcao?.language)
    }

    private fun detalheDaVoz(vozId: String, motor: String, idioma: String?): String {
        val rede = if (NetworkStatus.engineRequiresNetwork(motor)) {
            getString(R.string.livro_voz_online)
        } else {
            getString(R.string.livro_voz_offline)
        }
        val rotulo = rotuloDaVozDoLivro(vozId, motor, getString(R.string.livro_motor_android))
        return listOfNotNull(rotulo, idioma, rede).joinToString(" · ")
    }

    /** Grava a voz só neste livro; a velocidade que ele já tinha é mantida. */
    private fun aoEscolherVoz(voz: VoiceOption) {
        appPrefs.registrarEvento(com.jonjonesbr.audiobookgen.domain.EventoAprendizado.VOZ_DO_LIVRO_TROCADA.id)
        gravarVozDoLivro(voz)
        val extraFoco = when {
            voz.engine == "gemini" && SecurePreferences.getGeminiKeys(this).isNullOrBlank() -> "focar_chave_gemini"
            voz.engine == "elevenlabs" && SecurePreferences.getElevenLabsKey(this).isNullOrBlank() ->
                "focar_chave_elevenlabs"
            voz.engine == "openai" &&
                !com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.estaConfigurado(appPrefs.openAiTtsUrl) ->
                "focar_config_openai"
            voz.engine == "azure" &&
                !com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
                    SecurePreferences.getAzureSpeechKey(this),
                    appPrefs.azureSpeechRegion
                ) -> "focar_config_azure"
            else -> null
        }
        if (extraFoco != null) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra(extraFoco, true))
        }
    }

    /** Grava a voz no perfil deste livro e atualiza o cartão e o painel. Não registra evento de troca. */
    private fun gravarVozDoLivro(voz: VoiceOption) {
        val atual = GuidedBookPrefsStore.load(this, caminho())
        val velocidade = GuidedBookPrefsStore.velocidadeAoTrocarVoz(atual, voz.engine, voz.id, appPrefs)
        GuidedBookPrefsStore.save(this, caminho(), voz.id, voz.engine, velocidade)
        mostrarVoz()
        atualizarPainelVoz()
    }

    /**
     * Voz clonada aqui (painel ou seletor deste livro), já pronta para uso: vira a voz DESTE livro, como qualquer
     * escolha no seletor. Sem isso, a voz nova ficava só na lista e o livro continuava com a anterior.
     * Só grava: o evento de troca de voz (lições) vale para a escolha no seletor, não para o clone.
     */
    private fun aoCriarVozDoLivro(vozId: String) {
        VoiceCatalog.findAny(vozId)?.let(::gravarVozDoLivro)
    }

    /** Amostra da lista de vozes: a linha acompanha a fase até a prévia acabar, parar ou o teto (rb-29). */
    private fun ouvirAmostra(voz: VoiceOption, aoMudar: (FaseDaAmostra) -> Unit) {
        audiobookViewModel.pararPreview()
        val avisoConfig = when {
            voz.engine == "elevenlabs" && SecurePreferences.getElevenLabsKey(this).isNullOrBlank() ->
                R.string.toast_elevenlabs_configure_key
            voz.engine == "openai" &&
                !com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.estaConfigurado(appPrefs.openAiTtsUrl) ->
                R.string.toast_openai_configure
            voz.engine == "azure" &&
                !com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
                    SecurePreferences.getAzureSpeechKey(this),
                    appPrefs.azureSpeechRegion
                ) -> R.string.toast_azure_configure
            else -> null
        }
        if (avisoConfig != null) {
            Toast.makeText(this, avisoConfig, Toast.LENGTH_LONG).show()
            aoMudar(FaseDaAmostra.PARADA)
            return
        }
        val chave = SecurePreferences.getGeminiKeys(this)
        audiobookViewModel.prepararConfiguracoesPython(voz.engine, chave, appPrefs.pausaMs)
        lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val comparacao = comparacaoAtual()
            avisarRitmoDaComparacao(voz, comparacao)
            val amostra = pedidoDaAmostra(comparacao, appPrefs.ritmo) { VoiceCatalog.previewSampleText(voz) }
            val pedido = audiobookViewModel.gerarAmostra(
                voz.id, amostra.ritmo, voz.engine, chave, amostra.texto, amostra.comparar
            )
            if (pedido == null) aoMudar(FaseDaAmostra.PARADA)
            else audiobookViewModel.acompanharAmostra(pedido, aoMudar)
        }
    }

    // ── Menu ─────────────────────────────────────────────────────────────────

    private fun mostrarMenu(ancora: View) {
        val atual = livro ?: return
        PopupMenu(this, ancora).apply {
            menu.add(0, ACAO_DETALHES, 0, R.string.bib_acao_detalhes)
            menu.add(0, ACAO_APAGAR, 1, R.string.bib_acao_apagar)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    ACAO_DETALHES -> AcoesDoLivro.mostrarDetalhes(this@LivroActivity, atual)
                    ACAO_APAGAR -> AcoesDoLivro.confirmarApagar(this@LivroActivity, atual) { finish() }
                }
                true
            }
        }.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) audiobookViewModel.pararPreview()
    }

    companion object {
        const val EXTRA_ID = "livro_id"
        const val EXTRA_ABRIR_PAINEL_GERAR = "abrir_painel_gerar"
        /** Só o painel "Gerar audiobook" (vindo do leitor): fechar o painel fecha a tela. */
        const val EXTRA_SO_PAINEL = "so_painel"
        private const val ACAO_DETALHES = 1
        private const val ACAO_APAGAR = 2
        private const val BARRA_MAX = 1000
        private const val PCT_POR_MULTIPLICADOR = 100f
    }
}
