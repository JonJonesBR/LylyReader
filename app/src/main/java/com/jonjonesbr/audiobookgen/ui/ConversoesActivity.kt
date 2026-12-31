package com.jonjonesbr.audiobookgen.ui

import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.ConversaoPausadaStore
import com.jonjonesbr.audiobookgen.data.ajustesAlterados
import com.jonjonesbr.audiobookgen.data.QueueItem
import com.jonjonesbr.audiobookgen.data.QueueStatus
import com.jonjonesbr.audiobookgen.data.nomeNormalizadoParaDedupe
import com.jonjonesbr.audiobookgen.domain.AudiobookLibraryUseCase
import com.jonjonesbr.audiobookgen.domain.DicaDeBateria
import com.jonjonesbr.audiobookgen.domain.EventoAprendizado
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.ExportStatus
import com.jonjonesbr.audiobookgen.domain.MotivoParada
import com.jonjonesbr.audiobookgen.domain.PausaRegras
import com.jonjonesbr.audiobookgen.domain.TextosDeNotificacao
import com.jonjonesbr.audiobookgen.domain.semExtensaoDeAudio
import com.jonjonesbr.audiobookgen.service.ConversionQueueCoordinator
import com.jonjonesbr.audiobookgen.service.ConversionWorker
import com.jonjonesbr.audiobookgen.service.ControleDaConversao
import com.jonjonesbr.audiobookgen.service.PreviaDaConversao
import com.jonjonesbr.audiobookgen.service.QueueManager
import com.jonjonesbr.audiobookgen.util.BatteryOptimizationHelper
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.mostrarErro
import com.jonjonesbr.audiobookgen.util.tamanhoMbParaExibir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Tela "Conversões": o que está sendo gerado agora, a fila de processamento (a lista fica abaixo do cartão, ver
 * [FilaNaTelaDeConversoes]), o resultado e atalhos para os audiobooks. A tela da Fila antiga foi juntada aqui (C1).
 * Substitui a tela antiga de conversão: a conversão roda no WorkManager e aqui só se acompanha; a fila também roda aqui.
 * Ver Fase P do plano.
 */
class ConversoesActivity : AppCompatActivity() {

    private val dialogos = DialogosAbertos(this)
    private val avisoDeEspaco = AvisoDeEspaco(this)
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)

    private val viewModel: AudiobookViewModel by viewModels()
    private var tituloDoLivro: String = ""
    /** Resultado de uma conversão da fila (o evento do ViewModel já foi consumido para a fila seguir). */
    private var resultadoLocal: ConversionDoneEvent? = null
    private var eventoRegistrado = false
    /** Dados do job pausado para o card (lidos do disco; o disco é a fonte de verdade). */
    private var pausadaAtual: ConversaoPausadaStore.Pausada? = null
    /** Usuário tocou em Pausar; o worker ainda não parou. */
    private var pausandoLocal = false
    /** Token da execução em que Pausar foi tocado; se a execução mudar (troca de item da fila), o "Pausando" some. */
    private var tokenDaPausa: String? = null
    /** Usuário confirmou o descarte; o ViewModel apaga o arquivo em segundo plano, então a tela esconde o card antes. */
    private var pausadaOcultada = false
    /**
     * Trecho pronto para ouvir, confirmado para uma execução. Fica preso ao token dela: o que valia para o item
     * anterior da fila não passa para o seguinte. Null = ainda não confirmado (ou a execução mudou).
     */
    private var previaConfirmada: PreviaConfirmada? = null
    /** Última conferência no Python (relógio do aparelho): não confere a cada atualização de tela. */
    private var ultimaConferenciaMs = 0L
    private var conferindoPrevia = false

    private val prefsLegado get() = getSharedPreferences("audiobookgen_prefs", MODE_PRIVATE)

    private lateinit var cardAgora: View
    private lateinit var cardPronto: View
    private lateinit var cardErro: View
    private lateinit var cardPausada: View
    private lateinit var layoutVazio: View
    private lateinit var cardFila: View
    private lateinit var fila: FilaNaTelaDeConversoes

    override fun onCreate(savedInstanceState: Bundle?) {
        com.jonjonesbr.audiobookgen.util.ThemePrefs.aplicarNaActivity(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_conversoes)

        cardAgora = findViewById(R.id.cardConvAgora)
        cardPronto = findViewById(R.id.cardConvPronto)
        cardErro = findViewById(R.id.cardConvErro)
        cardPausada = findViewById(R.id.cardConvPausada)
        layoutVazio = findViewById(R.id.layoutConvVazio)
        cardFila = findViewById(R.id.cardConvFila)
        // Antes do uiState.collect abaixo: o collect roda já no onCreate e chama mostrar(), que mexe na fila.
        fila = FilaNaTelaDeConversoes(
            this,
            findViewById(R.id.recyclerConvFila),
            salvar = ::salvarFila,
            redesenhar = { salvarFila(); mostrar(viewModel.uiState.value) },
            aoLimparPausada = ::atualizarPausadaDoDisco,
        )

        tituloDoLivro = savedInstanceState?.getString(ESTADO_TITULO) ?: intent.getStringExtra(EXTRA_TITULO).orEmpty()

        // O destino do arquivo gerado é o escolhido nas preferências (pasta própria ou Downloads).
        viewModel.setPastaDestino(AppPrefs(this).pastaDestino?.let { Uri.parse(it) })

        findViewById<ImageButton>(R.id.btnVoltarConv).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnConvCancelar).setOnClickListener { confirmarCancelamento() }
        findViewById<Button>(R.id.btnConvPausar).setOnClickListener { pausarConversao() }
        findViewById<Button>(R.id.btnConvOuvirPrevia).setOnClickListener { ouvirPrevia() }
        findViewById<Button>(R.id.btnConvContinuar).setOnClickListener { continuarPausada() }
        findViewById<Button>(R.id.btnConvDescartar).setOnClickListener { confirmarDescarte() }
        findViewById<Button>(R.id.btnConvFecharPronto).setOnClickListener { fecharResultado() }
        findViewById<Button>(R.id.btnConvFecharErro).setOnClickListener { fecharResultado() }
        findViewById<Button>(R.id.btnConvTentarNovamente).setOnClickListener { tentarNovamente() }
        findViewById<Button>(R.id.btnConvIrBiblioteca).setOnClickListener { irParaAba(MeusLivrosActivity::class.java) }
        findViewById<Button>(R.id.btnConvVerAudiobooks).setOnClickListener { irParaAba(LibraryActivity::class.java) }
        findViewById<Button>(R.id.btnConvIniciarFila).setOnClickListener { rodarFila() }
        findViewById<Button>(R.id.btnConvLerTudoFila).setOnClickListener { fila.lerTudo() }
        findViewById<ImageButton>(R.id.btnAjudaConv).setOnClickListener { HelpActivity.start(this, HelpTopico.FILA) }
        findViewById<ImageButton>(R.id.btnConvMais).setOnClickListener { mostrarMenuMais(it) }

        tratarPedidoDeCancelamento(intent)

        // Sem repeatOnLifecycle de propósito: a fila precisa seguir para o próximo item mesmo com a tela apagada.
        lifecycleScope.launch { viewModel.uiState.collect { mostrar(it) } }

        lifecycleScope.launch {
            carregarFila()
            atualizarFila()
            acompanharConversaoEmAndamento()
            if (savedInstanceState != null) return@launch
            val arquivo = intent.getStringExtra(EXTRA_ARQUIVO) ?: intent.getStringExtra(EXTRA_LIVRO_CAMINHO)
            // Só em build de depuração: enfileira os arquivos do extra (separados por |) e inicia a fila, sem tocar na tela.
            val depuravel = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
            intent.getStringExtra(EXTRA_DEBUG_ENFILEIRAR)?.takeIf { depuravel }?.split("|")?.forEach {
                QueueManager.adicionar(File(it).name, it)
            }
            if (depuravel && intent.hasExtra(EXTRA_DEBUG_ENFILEIRAR)) salvarFila()
            when {
                intent.hasExtra(EXTRA_DEBUG_ENFILEIRAR) && depuravel -> rodarFila()
                intent.getBooleanExtra(EXTRA_INICIAR_FILA, false) -> rodarFila()
                arquivo != null -> iniciarPedido(arquivo)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ESTADO_TITULO, tituloDoLivro)
    }

    override fun onResume() {
        super.onResume()
        pausadaOcultada = false
        atualizarPausadaDoDisco()
    }

    /** Reabriu a tela com uma conversão (avulsa ou da fila) rodando no worker: volta a acompanhá-la. */
    private suspend fun acompanharConversaoEmAndamento() {
        if (viewModel.uiState.value.processando || !jaHaConversao()) return
        coordenador.sincronizar()
        coordenador.currentItem?.let { tituloDoLivro = TextosDeNotificacao.tituloDoArquivo(it.nome) }
        viewModel.acompanharTrabalhoAtual(coordenador.currentItem?.runToken)
    }

    // ── Início da conversão ──────────────────────────────────────────────────

    private fun iniciarPedido(arquivo: String) {
        val caminhoDoLivro = intent.getStringExtra(EXTRA_LIVRO_CAMINHO)
        val livroInteiro = intent.getBooleanExtra(EXTRA_LIVRO_INTEIRO, intent.getStringExtra(EXTRA_ARQUIVO) == null)
        val nome = intent.getStringExtra(EXTRA_NOME) ?: File(arquivo).nameWithoutExtension
        val voz = intent.getStringExtra(EXTRA_VOZ)
        val motor = intent.getStringExtra(EXTRA_MOTOR)
        val ritmo = intent.getIntExtra(EXTRA_RITMO, SEM_RITMO).takeIf { it != SEM_RITMO }
        val estilo = intent.getStringExtra(EXTRA_ESTILO) ?: "padrao"
        lifecycleScope.launch {
            if (bloqueadoPorPausada()) return@launch
            if (jaHaConversao()) {
                mostrarErro(R.string.conv_ja_andando)
                return@launch
            }
            if (bloqueadoPorFaltaDeRede(caminhoDoLivro, voz, motor, ritmo)) return@launch
            if (jaExisteAudiobook(nome) && !confirmarReconversao(nome)) return@launch
            resultadoLocal = null
            viewModel.pararPlayer()
            viewModel.iniciarConversao(arquivo, nome, caminhoDoLivro, livroInteiro, estilo, voz, motor, ritmo)
            avisosAoIniciar()
        }
    }

    private val pedidoNotificacoes =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Um aviso por vez: notificações desligadas têm prioridade; o de bateria fica para a próxima conversão. */
    private fun avisosAoIniciar() {
        if (!PermissoesDoApp.avisarNaConversaoUmaVez(this, pedidoNotificacoes)) sugerirBateriaSeNecessario()
    }

    /** Sugere, uma única vez, tirar o app da otimização de bateria (conversão longa com a tela apagada). Não bloqueia a conversão. */
    private fun sugerirBateriaSeNecessario() {
        val prefs = AppPrefs(this)
        if (!DicaDeBateria.deveSugerir(
                Build.VERSION.SDK_INT,
                BatteryOptimizationHelper.isIgnoringBatteryOptimizations(this),
                prefs.dicaBateriaVista
            )
        ) return
        if (isFinishing || isDestroyed) return
        prefs.dicaBateriaVista = true
        PermissoesDoApp.explicarBateria(this, motivo = R.string.bateria_motivo_conversao)
    }

    private fun bloqueadoPorFaltaDeRede(caminhoDoLivro: String?, voz: String?, motor: String?, ritmo: Int?): Boolean {
        val ajustes = viewModel.ajustesDoLivro(caminhoDoLivro, voz, motor, ritmo)
        val motorEfetivo = VoiceCatalog.effectiveEngine(ajustes.voz, ajustes.motor)
        val semRede = NetworkStatus.engineRequiresNetwork(motorEfetivo) && !NetworkStatus.isOnline(applicationContext)
        if (semRede) {
            AlertDialog.Builder(this)
                .setTitle(R.string.offline_titulo)
                .setMessage(R.string.offline_mensagem)
                .setPositiveButton(R.string.dialog_ok, null)
                .exibir()
        }
        return semRede
    }

    private suspend fun jaHaConversao(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            WorkManager.getInstance(applicationContext).getWorkInfosForUniqueWork(ConversionWorker.WORK_NAME).get()
                .any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
        }.getOrDefault(false)
    }

    // Compara pelo nome do arquivo: o nome mostrado pode ser o título da etiqueta, não o do arquivo.
    private suspend fun jaExisteAudiobook(nome: String): Boolean = withContext(Dispatchers.IO) {
        AudiobookLibraryUseCase.listar(applicationContext).any {
            nomeNormalizadoParaDedupe(semExtensaoDeAudio(it.nomeArquivo ?: it.nome)) == nomeNormalizadoParaDedupe(nome)
        }
    }

    /** Reconverter o mesmo livro sem perceber cria um audiobook duplicado; avisa antes (pode ser proposital: outra voz). */
    private suspend fun confirmarReconversao(nome: String): Boolean = suspendCancellableCoroutine { cont ->
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_audiobook_duplicado_title)
            .setMessage(getString(R.string.dialog_audiobook_duplicado_msg, nome))
            .setPositiveButton(R.string.dialog_audiobook_duplicado_confirmar) { _, _ -> if (cont.isActive) cont.resume(true) }
            .setNegativeButton(R.string.btn_cancelar) { _, _ -> if (cont.isActive) cont.resume(false) }
            .setOnCancelListener { if (cont.isActive) cont.resume(false) }
            .exibir()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        tratarPedidoDeCancelamento(intent)
    }

    /** Botão "Cancelar" da notificação: abre a confirmação. O extra é removido para não reabrir em recriação. */
    private fun tratarPedidoDeCancelamento(intent: Intent?) {
        if (intent?.hasExtra(EXTRA_CONFIRMAR_CANCELAR) != true) return
        intent.removeExtra(EXTRA_CONFIRMAR_CANCELAR)
        confirmarCancelamento()
    }

    private fun confirmarCancelamento() {
        AlertDialog.Builder(this)
            .setTitle(R.string.conv_cancelar)
            .setMessage(R.string.conv_cancelar_msg)
            .setPositiveButton(R.string.conv_cancelar) { _, _ -> viewModel.cancelarProcessamento() }
            .setNegativeButton(R.string.conv_continuar, null)
            .exibir()
    }

    /** Confere, fora da thread principal, se já há trecho pronto e ativa o botão "Ouvir". Uma conferência por vez. */
    private fun conferirPrevia() {
        if (conferindoPrevia) return
        conferindoPrevia = true
        ultimaConferenciaMs = SystemClock.elapsedRealtime()
        val token = viewModel.uiState.value.progressoRunToken
        lifecycleScope.launch {
            val pronta = try {
                PythonEngineUseCase(applicationContext).haPrevia()
            } finally {
                conferindoPrevia = false
            }
            // O resultado pode chegar depois do fim da conversão ou de uma troca de item da fila: só vale para a
            // mesma execução, enquanto ela ainda roda.
            val atual = viewModel.uiState.value
            if (atual.processando && atual.progressoRunToken == token) {
                previaConfirmada = if (pronta) PreviaConfirmada(token) else null
                findViewById<Button>(R.id.btnConvOuvirPrevia).isEnabled = pronta
            }
        }
    }

    /** Há trecho pronto para a execução que a tela está mostrando agora. */
    private fun previaProntaParaAtual(estado: AudiobookUiState): Boolean {
        val confirmada = previaConfirmada ?: return false
        return confirmada.runToken == estado.progressoRunToken
    }

    /** Toca o que já foi gerado da conversão em andamento. Sem trecho pronto, avisa em vez de tocar. */
    private fun ouvirPrevia() {
        val id = viewModel.trabalhoObservado ?: return
        if (!PreviaDaConversao.emCurso(id)) return
        lifecycleScope.launch {
            val caminho = PythonEngineUseCase(applicationContext).gerarPrevia()
            if (caminho == null) {
                Toast.makeText(this@ConversoesActivity, R.string.conv_previa_sem_blocos, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (id != viewModel.trabalhoObservado ||
                !PreviaDaConversao.registrar(this@ConversoesActivity, id, caminho)
            ) {
                return@launch
            }
            val titulo = tituloNaTela(viewModel.uiState.value)
            viewModel.iniciarPlayer(caminho, getString(R.string.conv_previa_titulo, titulo))
        }
    }

    // ── Pausar, continuar e descartar ────────────────────────────────────────

    private fun pausarConversao() {
        pausandoLocal = true
        tokenDaPausa = viewModel.uiState.value.progressoRunToken
        findViewById<Button>(R.id.btnConvPausar).isEnabled = false
        ControleDaConversao.pedirPausa(this, MotivoParada.PAUSAR)
        mostrar(viewModel.uiState.value)
    }

    /** Uma conversão pausada impede iniciar outra (ela guarda o único job pausado). */
    private fun bloqueadoPorPausada(): Boolean {
        val bloqueado = !PausaRegras.podeIniciarNovaConversao(ConversaoPausadaStore.existe(applicationContext))
        if (bloqueado) mostrarErro(R.string.conv_pausada_bloqueia)
        return bloqueado
    }

    private fun continuarPausada() {
        // Desabilita no clique (o ViewModel também ignora duplo toque); a volta reabilita.
        findViewById<Button>(R.id.btnConvContinuar).isEnabled = false
        lifecycleScope.launch {
            val alterados = withContext(Dispatchers.IO) {
                ajustesAlterados(applicationContext, ConversaoPausadaStore.carregar(applicationContext)?.job)
            }
            if (alterados == null) {
                retomar()
            } else if (!isFinishing && !isDestroyed) {
                findViewById<Button>(R.id.btnConvContinuar).isEnabled = true
                val compativel = alterados.compativel
                AlertDialog.Builder(this@ConversoesActivity)
                    .setTitle(R.string.conv_ajustes_mudaram)
                    .setMessage(if (compativel) R.string.conv_ajustes_opcoes else R.string.conv_ajustes_antigos)
                    .apply {
                        if (compativel) setPositiveButton(R.string.conv_ajustes_manter) { _, _ -> retomar() }
                    }
                    .setNeutralButton(R.string.conv_ajustes_reiniciar) { _, _ -> retomar(alterados.chave) }
                    .setNegativeButton(R.string.btn_cancelar, null)
                    .exibir()
            }
        }
    }

    private fun retomar(reiniciarJob: String = "continuar") {
        findViewById<Button>(R.id.btnConvContinuar).isEnabled = false
        viewModel.retomarConversaoPausada(
            reiniciarJob = reiniciarJob,
            aoFalhar = { falha ->
                findViewById<Button>(R.id.btnConvContinuar).isEnabled = true
                val mensagem = when (falha) {
                    RetomadaFalha.JA_HA_CONVERSAO -> R.string.conv_ja_andando
                    RetomadaFalha.SEM_JOB -> R.string.conv_pausada_sem_job
                    RetomadaFalha.ARQUIVO_AUSENTE -> R.string.conv_pausada_arquivo_ausente
                    RetomadaFalha.FALHA_AO_INICIAR -> R.string.conv_pausada_falha_retomar
                }
                mostrarErro(mensagem)
                atualizarPausadaDoDisco()
            },
            aoAceitar = {
                // Job saiu do disco e foi enfileirado: a tela passa a acompanhar a execução (fila ou avulsa).
                coordenador.sincronizar()
                // O título guardado na pausa é o do livro; o nome do item da fila só entra se ele faltar.
                tituloDoLivro = pausadaAtual?.titulo?.takeIf { it.isNotBlank() }
                    ?: coordenador.currentItem?.let { TextosDeNotificacao.tituloDoArquivo(it.nome) }.orEmpty()
                atualizarFila()
            }
        )
    }

    private fun confirmarDescarte() {
        AlertDialog.Builder(this)
            .setTitle(R.string.conv_descartar)
            .setMessage(R.string.conv_descartar_confirma)
            .setPositiveButton(R.string.conv_descartar) { _, _ ->
                viewModel.descartarConversaoPausada()
                pausadaAtual = null
                pausadaOcultada = true
                mostrar(viewModel.uiState.value)
            }
            .setNegativeButton(R.string.btn_cancelar, null)
            .exibir()
    }

    /** Relê o job pausado do disco (fora da thread principal) e atualiza o card. */
    private fun atualizarPausadaDoDisco() {
        lifecycleScope.launch {
            pausadaAtual = withContext(Dispatchers.IO) { ConversaoPausadaStore.carregar(applicationContext) }
            mostrar(viewModel.uiState.value)
        }
    }

    /** Card "Pausada" aparece se há job pausado no disco e o usuário não acabou de descartá-lo. */
    private fun pausadaVisivel(): Boolean = !pausadaOcultada && ConversaoPausadaStore.existe(applicationContext)

    private fun mostrarPausada() {
        mostrarSo(cardPausada)
        findViewById<Button>(R.id.btnConvContinuar).isEnabled = true
        val pausada = pausadaAtual
        findViewById<TextView>(R.id.tvConvPausadaLivro).text = pausada?.titulo.orEmpty()
        findViewById<TextView>(R.id.tvConvPausadaPct).text = pausada?.let { getString(R.string.conv_pausada_pct, it.pct) }.orEmpty()
    }

    // ── Fila de processamento ────────────────────────────────────────────────

    private suspend fun carregarFila() = QueueManager.garantirCarregada(applicationContext, prefsLegado)

    private fun salvarFila() = QueueManager.persistir(applicationContext, prefsLegado)

    /** Processa o próximo item pendente da fila; ao terminar (ver [aoConcluirNaFila]) segue para o seguinte. */
    private fun rodarFila() {
        lifecycleScope.launch {
            if (bloqueadoPorPausada() || bloqueadoPorConversaoAndando()) return@launch
            val proximo = QueueManager.proximoPendente()
            if (proximo == null) {
                Toast.makeText(this@ConversoesActivity, R.string.conv_fila_vazia, Toast.LENGTH_SHORT).show()
                atualizarFila()
                return@launch
            }
            if (!liberadoParaIniciar(proximo)) return@launch
            val inicio = coordenador.startNext(AppPrefs(applicationContext).motorTts) ?: return@launch
            resultadoLocal = null
            salvarFila()
            tituloDoLivro = TextosDeNotificacao.tituloDoArquivo(inicio.item.nome)
            viewModel.pararPlayer()
            viewModel.iniciarConversao(
                arquivo = inicio.item.caminhoLocal,
                nomeAudiobook = File(inicio.item.nome).nameWithoutExtension,
                caminhoDoLivro = inicio.item.caminhoLocal,
                livroInteiro = true,
                runToken = inicio.runToken,
                filaItemId = inicio.item.id
            )
            avisosAoIniciar()
            atualizarFila()
        }
    }

    private suspend fun bloqueadoPorConversaoAndando(): Boolean {
        val andando = jaHaConversao()
        if (andando) mostrarErro(R.string.conv_ja_andando)
        return andando
    }

    /**
     * Rede e espaço antes de iniciar [item]. O aviso de espaço só alerta (o item segue pendente se o usuário desistir),
     * mas espera a resposta: pausa, conversão em andamento e o próximo da fila são conferidos de novo depois.
     */
    private suspend fun liberadoParaIniciar(item: QueueItem): Boolean {
        val confirmado = !bloqueadoPorFaltaDeRede(item.caminhoLocal, null, null, null) &&
            avisoDeEspaco.podeIniciarDaFila(item.caminhoLocal) &&
            !bloqueadoPorPausada() &&
            !bloqueadoPorConversaoAndando()
        return confirmado && QueueManager.proximoPendente()?.id == item.id
    }

    /**
     * Um item da fila terminou (sucesso, erro ou cancelamento). Quem fecha o item e inicia o próximo é o worker, mesmo sem esta
     * tela; aqui só se reconhece o próximo em andamento (e passa a acompanhá-lo) ou, se acabou, mostra o resultado.
     */
    private fun aoConcluirNaFila(evento: ConversionDoneEvent) {
        coordenador.sincronizar()
        viewModel.consumirEventoConversao()
        // O trecho pronto era do item que acabou: o próximo começa sem ele (o token também já o separa).
        previaConfirmada = null
        if (evento is ConversionDoneEvent.Sucesso) AppPrefs(this).registrarEvento(EventoAprendizado.AUDIOBOOK_GERADO.id)
        val proximo = coordenador.currentItem
        if (proximo != null) {
            tituloDoLivro = TextosDeNotificacao.tituloDoArquivo(proximo.nome)
            viewModel.acompanharTrabalhoAtual(proximo.runToken)
        } else {
            resultadoLocal = evento
        }
        atualizarFila()
        if (proximo == null) mostrar(viewModel.uiState.value)
    }

    /**
     * Título do cartão "Agora" e da prévia: o nome que o worker informa (o do livro); sem ele, o título da tela.
     */
    private fun tituloNaTela(estado: AudiobookUiState): String =
        estado.progressoNome?.takeIf { it.isNotBlank() }
            ?: tituloDoLivro.ifBlank { getString(R.string.conv_agora_generico) }

    /** Atualiza a seção da fila. Sem itens, a seção e o ⋮ somem (C2): não há o que iniciar nem ler. */
    private fun atualizarFila() {
        val resumo = QueueManager.resumo()
        val temItens = resumo.total > 0
        cardFila.visibility = if (temItens) View.VISIBLE else View.GONE
        findViewById<ImageButton>(R.id.btnConvMais).visibility = if (temItens) View.VISIBLE else View.GONE
        val estado = viewModel.uiState.value
        fila.mostrar(estado.progressoPct.takeIf { estado.processando })
        if (!temItens) return
        // Com itens, o vazio ("Abra um livro…") contradiz a lista. Ele volta pelo mostrar() quando a fila esvaziar.
        layoutVazio.visibility = View.GONE
        val resumoView = findViewById<TextView>(R.id.tvConvFilaResumo)
        resumoView.visibility = if (resumo.pendentes > 0) View.VISIBLE else View.GONE
        if (resumo.pendentes > 0) {
            resumoView.text =
                resources.getQuantityString(R.plurals.conv_fila_resumo, resumo.pendentes, resumo.pendentes)
        }
        val podeIniciar = resumo.pendentes > 0 && !estado.processando && !pausadaVisivel()
        findViewById<Button>(R.id.btnConvIniciarFila).visibility = if (podeIniciar) View.VISIBLE else View.GONE
    }

    /**
     * ⋮ da fila: limpar. Com item rodando ou pausado, o botão só limpa o que já terminou (concluído ou com erro),
     * então o rótulo segue essa ação. Sem nada para limpar, o item fica desativado.
     */
    private fun mostrarMenuMais(ancora: View) {
        val resumo = QueueManager.resumo()
        val ativo = resumo.processando + resumo.pausados > 0
        PopupMenu(this, ancora).apply {
            val titulo = if (ativo) R.string.btn_limpar_historico else R.string.conv_menu_limpar_fila
            val limpar = menu.add(0, MENU_LIMPAR_FILA, 0, titulo)
            limpar.isEnabled = if (ativo) resumo.concluidos + resumo.erros > 0 else resumo.total > 0
            setOnMenuItemClickListener {
                confirmarLimparFila(ativo)
                true
            }
        }.show()
    }

    private fun confirmarLimparFila(soHistorico: Boolean) {
        val titulo = if (soHistorico) R.string.btn_limpar_historico else R.string.conv_menu_limpar_fila
        val mensagem = if (soHistorico) R.string.conv_fila_limpar_historico_msg else R.string.conv_fila_limpar_tudo_msg
        AlertDialog.Builder(this)
            .setTitle(titulo)
            .setMessage(mensagem)
            .setPositiveButton(titulo) { _, _ -> limparFila() }
            .setNegativeButton(R.string.btn_cancelar, null)
            .exibir()
    }

    /** Mesma regra de sempre: com item rodando ou pausado, tira só o que já terminou; senão esvazia a fila. */
    private fun limparFila() {
        val ativo = QueueManager.items.any { it.status == QueueStatus.PROCESSANDO || it.status == QueueStatus.PAUSADO }
        if (ativo) QueueManager.limparNaoAtivos() else QueueManager.items.clear()
        salvarFila()
        mostrar(viewModel.uiState.value)
    }

    // ── Estado na tela ───────────────────────────────────────────────────────

    private fun mostrar(estado: AudiobookUiState) {
        val evento = estado.conversionDone
        if (evento != null && coordenador.isProcessingQueue) {
            aoConcluirNaFila(evento)
            return
        }
        val exibir = evento ?: resultadoLocal
        if (!estado.processando || estado.progressoRunToken != tokenDaPausa) pausandoLocal = false
        if (!estado.processando) {
            previaConfirmada = null
            ultimaConferenciaMs = 0L
        }
        when {
            estado.processando -> {
                mostrarSo(cardAgora)
                findViewById<TextView>(R.id.tvConvLivro).text = tituloNaTela(estado)
                findViewById<TextView>(R.id.tvConvStatus).text = when {
                    pausandoLocal -> getString(R.string.conv_pausando)
                    else -> estado.statusMessage.ifBlank { getString(R.string.status_starting) }
                }
                findViewById<Button>(R.id.btnConvPausar).isEnabled = !pausandoLocal
                findViewById<ProgressBar>(R.id.pbConv).progress = estado.progressoPct
                // "Ouvir" só ativa com trecho pronto (a mesma regra da prévia); até lá, confere no Python,
                // no máximo a cada 5 s.
                val pronta = previaProntaParaAtual(estado)
                findViewById<Button>(R.id.btnConvOuvirPrevia).isEnabled = pronta
                val intervaloVencido = SystemClock.elapsedRealtime() - ultimaConferenciaMs >= INTERVALO_CONFERENCIA_MS
                if (!pronta && intervaloVencido) conferirPrevia()
                val naFila = coordenador.isProcessingQueue
                findViewById<TextView>(R.id.tvConvFilaPos).apply {
                    visibility = if (naFila) View.VISIBLE else View.GONE
                    if (naFila) text = getString(R.string.conv_na_fila, QueueManager.contarPendentes())
                }
            }
            exibir is ConversionDoneEvent.Sucesso -> mostrarPronto(exibir)
            exibir is ConversionDoneEvent.Erro -> {
                mostrarSo(cardErro)
                findViewById<TextView>(R.id.tvConvErroMsg).text = exibir.mensagem
                findViewById<Button>(R.id.btnConvTentarNovamente).visibility =
                    if (viewModel.podeTentarNovamente()) View.VISIBLE else View.GONE
            }
            exibir is ConversionDoneEvent.Cancelada -> {
                viewModel.consumirEventoConversao()
                resultadoLocal = null
                Toast.makeText(this, R.string.status_conversion_canceled, Toast.LENGTH_SHORT).show()
            }
            exibir is ConversionDoneEvent.Pausada || pausadaVisivel() -> {
                if (exibir is ConversionDoneEvent.Pausada) {
                    viewModel.consumirEventoConversao()
                    resultadoLocal = null
                    pausadaOcultada = false
                    Toast.makeText(this, R.string.status_conversion_paused, Toast.LENGTH_SHORT).show()
                    atualizarPausadaDoDisco()
                }
                mostrarPausada()
            }
            else -> mostrarSo(layoutVazio)
        }
        atualizarFila()
    }

    private fun fecharResultado() {
        resultadoLocal = null
        viewModel.consumirEventoConversao()
        mostrar(viewModel.uiState.value)
    }

    private fun tentarNovamente() {
        resultadoLocal = null
        if (!viewModel.tentarNovamente()) {
            findViewById<Button>(R.id.btnConvTentarNovamente).visibility = View.GONE
            // O arquivo sumiu depois do erro: avisa e leva à biblioteca para escolher o livro de novo.
            mostrarErro(
                R.string.conv_arquivo_sumiu,
                getString(R.string.conv_ir_biblioteca) to { irParaAba(MeusLivrosActivity::class.java) },
            )
        }
    }

    private fun mostrarSo(alvo: View) {
        listOf(cardAgora, cardPronto, cardErro, cardPausada, layoutVazio).forEach { it.visibility = if (it === alvo) View.VISIBLE else View.GONE }
    }

    private fun mostrarPronto(evento: ConversionDoneEvent.Sucesso) {
        mostrarSo(cardPronto)
        if (!eventoRegistrado) {
            eventoRegistrado = true
            AppPrefs(this).registrarEvento(EventoAprendizado.AUDIOBOOK_GERADO.id)
        }
        // Mesmo título da notificação de concluída: o do livro (informado pelo worker); sem ele, o nome do arquivo.
        val nome = evento.titulo?.takeIf { it.isNotBlank() }
            ?: TextosDeNotificacao.nomeDaConversao(evento.caminho)
            ?: File(evento.caminho).nameWithoutExtension
        findViewById<TextView>(R.id.tvConvProntoInfo).text =
            getString(
                R.string.conv_pronto_info,
                nome,
                evento.duracao,
                tamanhoMbParaExibir(evento.tamanhoMb, resources.configuration.locales[0]),
            )
        val aviso = findViewById<TextView>(R.id.tvConvProntoAviso)
        val exportou = evento.exportStatus is ExportStatus.Sucesso
        aviso.visibility = if (exportou) View.GONE else View.VISIBLE
        if (!exportou) aviso.setText(R.string.conv_exportar_falhou)
        findViewById<Button>(R.id.btnConvOuvir).setOnClickListener {
            ouvirComPrevia(dialogos, evento.caminho) { posicao ->
                viewModel.iniciarPlayer(evento.caminho, nome, posicao)
                irParaAba(LibraryActivity::class.java)
            }
        }
        findViewById<Button>(R.id.btnConvCompartilhar).setOnClickListener { compartilhar(evento) }
    }

    private fun compartilhar(evento: ConversionDoneEvent.Sucesso) {
        val uri = (evento.exportStatus as? ExportStatus.Sucesso)?.result?.destUri
            ?: runCatching { FileProvider.getUriForFile(this, "${packageName}.fileprovider", File(evento.caminho)) }.getOrNull()
            ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = com.jonjonesbr.audiobookgen.domain.mimeParaCompartilhar(
                this@ConversoesActivity, uri, File(evento.caminho),
            )
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_audiobook_chooser)))
    }

    private fun irParaAba(destino: Class<out AppCompatActivity>) {
        val intent = Intent(this, destino)
        if (destino == MeusLivrosActivity::class.java) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    /** Trecho pronto confirmado para a execução [runToken] (null = conversão avulsa, sem fila). */
    private class PreviaConfirmada(val runToken: String?)

    companion object {
        /** Pedido vindo da notificação de conversão para abrir a confirmação de cancelamento. */
        const val EXTRA_CONFIRMAR_CANCELAR = "extra_conv_confirmar_cancelar"
        /** Arquivo a converter (o livro ou um trecho em texto). Sem ele, [EXTRA_LIVRO_CAMINHO] é o arquivo (livro inteiro). */
        const val EXTRA_ARQUIVO = "extra_conv_arquivo"
        /** Livro da biblioteca de onde vêm voz, velocidade e tom (e o vínculo do MP3 quando é o livro inteiro). */
        const val EXTRA_LIVRO_CAMINHO = "extra_conv_livro_caminho"
        const val EXTRA_LIVRO_INTEIRO = "extra_conv_livro_inteiro"
        const val EXTRA_NOME = "extra_conv_nome"
        const val EXTRA_TITULO = "extra_conv_titulo"
        const val EXTRA_VOZ = "extra_conv_voz"
        const val EXTRA_MOTOR = "extra_conv_motor"
        const val EXTRA_RITMO = "extra_conv_ritmo"
        const val EXTRA_ESTILO = "extra_conv_estilo"
        /** Começa a processar a fila (vindo da tela principal). */
        const val EXTRA_INICIAR_FILA = "extra_conv_iniciar_fila"
        const val EXTRA_DEBUG_ENFILEIRAR = "extra_debug_enfileirar"
        private const val SEM_RITMO = -1
        private const val MENU_LIMPAR_FILA = 1
        /** Intervalo mínimo entre duas conferências no Python (cada uma lê o progresso e os arquivos de bloco). */
        private const val INTERVALO_CONFERENCIA_MS = 5_000L
        private const val ESTADO_TITULO = "estado_titulo"
        private const val TAG = "ConversoesActivity"

        /** Sobrevive à recriação da tela (rotação): o item em andamento da fila precisa continuar sendo reconhecido. */
        private val coordenador = ConversionQueueCoordinator()
    }
}
