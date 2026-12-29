package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.PlayerState
import android.graphics.Typeface
import android.os.Bundle
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedState
import com.jonjonesbr.audiobookgen.service.SleepTimerManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.tabs.TabLayout
import com.jonjonesbr.audiobookgen.util.DestinoLateral
import com.jonjonesbr.audiobookgen.util.GestoArraste
import com.jonjonesbr.audiobookgen.util.aplicarPaddingInferiorSoNaSobreposicao
import com.jonjonesbr.audiobookgen.util.formatarTempo
import com.jonjonesbr.audiobookgen.util.abrirExpandida
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.util.textosDaSoneca
import com.jonjonesbr.audiobookgen.util.rotuloSonecaMiniPlayer
import com.jonjonesbr.audiobookgen.util.rotuloVelocidade
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Activity base que gerencia o mini-player colapsível.
 * Todas as Activities do app devem estender esta classe.
 * A subclasse deve ter view_mini_player.xml incluído no seu layout.
 */
abstract class BasePlayerActivity : AppCompatActivity() {

    protected var playerService: AudioPlayerService? = null
    private var serviceBound = false
    // true enquanto o bind foi aceito pelo sistema (pode ser antes de onServiceConnected).
    private var bindeado = false
    private var playerExpanded = false
    // Última velocidade destacada nos botões do mini-player: só mexe nas views quando ela muda.
    private var velocidadeMarcada: Float? = null
    // Fonte original de cada botão de velocidade (a do Material3, sans-serif-medium): o negrito parte dela,
    // senão setTypeface(null, …) trocaria a família e os botões ficariam com outro peso que -15s/+15s.
    private val tipografiaDosBotoesVelocidade = mutableMapOf<Int, Typeface>()

    // O mini-player exibe o player de áudio OU o indicador de leitura guiada (mutuamente
    // exclusivos). O root fica visível se qualquer um dos dois estiver ativo.
    private var audioVisivel = false
    private var audioVisivelAnterior = false
    private var guidedAtivo = false

    /** Sobrescrito por subclasses pra abrir o mini-player já maximizado quando a reprodução
     * começa (ex.: MainActivity, quando o usuário ouve um audiobook da biblioteca sem ter
     * nada carregado pra conversão — nesse caso não há por que começar minimizado). */
    override fun onCreate(savedInstanceState: Bundle?) {
        com.jonjonesbr.audiobookgen.util.ThemePrefs.aplicarNaActivity(this)
        super.onCreate(savedInstanceState)
        // Importar/exportar pronúncias e presets de elenco sobrevive a girar a tela: registrar no onCreate.
        PronunciationDialog.prepararRetornos(this)
        ElencoPresetTransfer.prepararRetornos(this)
        // repeatOnLifecycle já pausa/retoma a coleta conforme STARTED; registrar uma vez aqui (e não em onStart).
        observarSonecaMiniPlayer()
    }

    protected open fun deveExpandirMiniPlayerAoIniciar(): Boolean = false

    // ── Arraste ──────────────────────────────────────────────────────────────
    // Lateral: troca as abas internas e, delas, segue para a tela principal vizinha (só nas telas de topo).
    // Vertical sobre o mini player: abre/recolhe (em todas as telas).

    /** Tela da barra inferior que esta Activity é; null = sem arraste lateral (ex.: leitor). */
    protected open fun abaPrincipal(): AbaPrincipal? = null

    /** Abas internas que o arraste lateral percorre antes de passar à tela vizinha. */
    protected open fun abasInternas(): TabLayout? = null

    /** Desliga o arraste lateral enquanto algo ocupa o lugar das abas (ex.: página aberta nos Ajustes). */
    protected open fun arrasteLateralLigado(): Boolean = true

    private val arraste by lazy {
        ArrasteNaTela(
            activity = this,
            lateralLigado = { abaPrincipal() != null && arrasteLateralLigado() },
            aoArrastarLateral = ::arrastarLateral,
            sobreMiniPlayer = ::sobreMiniPlayerAudio,
            aoArrastarMiniPlayer = { paraCima ->
                val root = findViewById<View>(R.id.miniPlayerRoot)
                // O áudio pode ter fechado durante o arraste: aí não há o que abrir.
                if (root != null && audioVisivel && paraCima != playerExpanded) {
                    toggleExpandido(root, forcarExpandido = paraCima)
                }
            }
        )
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = arraste.despachar(ev) { super.dispatchTouchEvent(it) }

    // Uma troca de tela por vez: dois arrastes rápidos antes da animação terminar abririam a mesma tela duas vezes.
    private var trocandoDeTela = false

    override fun onResume() {
        super.onResume()
        trocandoDeTela = false
    }

    private fun arrastarLateral(paraFrente: Boolean) {
        val atual = abaPrincipal() ?: return
        if (trocandoDeTela) return
        val abas = abasInternas()?.takeIf { it.isShown }
        val destino = GestoArraste.destinoLateral(
            paraFrente, abas?.selectedTabPosition ?: -1, abas?.tabCount ?: 0,
            atual.ordinal, AbaPrincipal.values().size
        )
        when (destino) {
            is DestinoLateral.AbaInterna -> abas?.getTabAt(destino.indice)?.select()
            is DestinoLateral.TelaPrincipal -> {
                trocandoDeTela = true
                NavegacaoPrincipal.abrirAba(
                    this, atual, AbaPrincipal.values()[destino.indice],
                    ultimaAbaInterna = destino.ultimaAbaInterna, deslizarParaFrente = paraFrente
                )
            }
            DestinoLateral.Nenhum -> Unit
        }
    }

    /** Barra ou parte aberta do player de áudio (não o indicador da leitura guiada, que fica no mesmo bloco). */
    private fun sobreMiniPlayerAudio(x: Float, y: Float): Boolean {
        val root = if (audioVisivel) findViewById<View>(R.id.miniPlayerRoot)?.takeIf { it.isShown } else null
        if (root == null) return false
        val guiado = root.findViewById<View>(R.id.guidedIndicatorBar)
        return contemNaJanela(root, x, y) && !(guiado != null && guiado.isShown && contemNaJanela(guiado, x, y))
    }

    private fun contemNaJanela(view: View, x: Float, y: Float): Boolean {
        val pos = IntArray(2)
        view.getLocationInWindow(pos)
        return x >= pos[0] && x < pos[0] + view.width && y >= pos[1] && y < pos[1] + view.height
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (savedInstanceState == null) abrirNaUltimaAbaSePedido(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        abrirNaUltimaAbaSePedido(intent)
    }

    /** Chegou pelo arraste lateral voltando: abre na última aba interna, como quem volta uma página. */
    private fun abrirNaUltimaAbaSePedido(intent: Intent) {
        if (!intent.getBooleanExtra(NavegacaoPrincipal.EXTRA_ULTIMA_ABA_INTERNA, false)) return
        intent.removeExtra(NavegacaoPrincipal.EXTRA_ULTIMA_ABA_INTERNA)
        val abas = abasInternas() ?: return
        abas.getTabAt(abas.tabCount - 1)?.select()
    }

    private var serviceObserverJob: kotlinx.coroutines.Job? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            playerService = (service as AudioPlayerService.AudioBinder).getService()
            serviceBound  = true
            serviceObserverJob?.cancel()
            serviceObserverJob = observarEstadoServico()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            serviceObserverJob?.cancel()
            serviceObserverJob = null
            playerService = null
            serviceBound  = false
        }
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, AudioPlayerService::class.java)
        bindeado = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    /** Contagem regressiva da soneca no botão do mini-player: "Timer" desarmada, só a contagem armada
     *  (o ícone fica no início, via app:icon).
     *  Achado real (2026-09-16): o botão nunca teve essa atualização, só o texto fixo do XML. A notificação já mostra o
     *  texto certo internamente (`android.text`, confirmado via dumpsys), mas o layout de mídia
     *  redesenhado do Android moderno ignora esse texto e mostra o nome do app no lugar — fora
     *  do controle do app; aqui pelo menos garante que a contagem apareça em algum lugar. */
    private fun observarSonecaMiniPlayer() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // O mini-player não oferece a soneca "fim do capítulo" (sem token), mas o texto segue o modo
                // para não mostrar a contagem errada se ela estiver armada pela leitura guiada.
                combine(SleepTimerManager.remainingMs, SleepTimerManager.fimDoCapitulo) { restanteMs, cap ->
                    Pair(textosDaSoneca(restanteMs, cap), rotuloSonecaMiniPlayer(restanteMs, cap))
                }.collect { (textos, rotulo) ->
                    val btn = findViewById<View>(R.id.miniPlayerRoot)
                        ?.findViewById<android.widget.Button?>(R.id.miniPlayerSleepTimer)
                        ?: return@collect
                    btn.text = rotulo
                    // Como o chip da guiada: a contagem vai só para a descrição, sem anúncio (a11y-5).
                    btn.contentDescription = textos.descricao
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (bindeado) {
            runCatching { unbindService(serviceConnection) }
            bindeado = false
        }
        serviceBound = false
        playerService = null
        serviceObserverJob?.cancel()
        serviceObserverJob = null
    }

    private fun observarEstadoServico(): kotlinx.coroutines.Job {
        return lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                playerService?.state?.collect { ps ->
                    atualizarMiniPlayer(ps)
                    aoMudarEstadoDoPlayer(ps)
                }
            }
        }
    }

    /**
     * Cada estado do serviço, depois de atualizar o mini-player. Telas que mostram o estado do player em outro
     * lugar (os cartões da Biblioteca) seguem esta mesma fonte, para não ficar atrás do mini-player.
     */
    protected open fun aoMudarEstadoDoPlayer(ps: PlayerState) {
        // Por padrão nada: só as telas que mostram o estado do player sobrescrevem.
    }

    private fun atualizarRootVisivel(root: View) {
        root.visibility = if (audioVisivel || guidedAtivo) View.VISIBLE else View.GONE
    }

    /** Telas que mostram a própria barra da leitura guiada escondem o mini player do audiobook enquanto ela aparece. */
    protected open fun ocultarMiniPlayerAudio(): Boolean = false

    /** Reaplica a visibilidade do mini player (ex.: a barra da leitura guiada apareceu ou sumiu). */
    protected fun reavaliarMiniPlayer() {
        val estado = playerService?.state?.value
        if (estado != null) {
            atualizarMiniPlayer(estado)
        } else if (ocultarMiniPlayerAudio()) {
            findViewById<View>(R.id.miniPlayerRoot)?.visibility = View.GONE
        }
    }

    private fun atualizarMiniPlayer(state: PlayerState) {
        val root = findViewById<View>(R.id.miniPlayerRoot) ?: return

        audioVisivel = state.isVisible && !ocultarMiniPlayerAudio()
        val acabouDeIniciar = audioVisivel && !audioVisivelAnterior
        audioVisivelAnterior = audioVisivel
        root.findViewById<View>(R.id.miniPlayerBar)?.visibility =
            if (audioVisivel) View.VISIBLE else View.GONE
        if (!audioVisivel) {
            root.findViewById<View>(R.id.miniPlayerExpanded)?.visibility = View.GONE
            playerExpanded = false
            // Sem isto, ao voltar recolhido, o botão mantinha o ícone e a descrição de "recolher".
            atualizarBotoesDaBarra(root)
        } else if (acabouDeIniciar && deveExpandirMiniPlayerAoIniciar()) {
            toggleExpandido(root, forcarExpandido = true)
        }
        atualizarRootVisivel(root)
        if (!audioVisivel) return

        val nomeView        = root.findViewById<TextView>(R.id.miniPlayerNome)
        val playPauseMini   = root.findViewById<ImageButton>(R.id.miniPlayerPlayPause)
        val playPauseGrande = root.findViewById<ImageButton>(R.id.miniPlayerPlayPauseGrande)
        val tempoView       = root.findViewById<TextView>(R.id.miniPlayerTempo)
        val seekBar         = root.findViewById<SeekBar>(R.id.miniPlayerSeek)
        val btnLerLivro      = root.findViewById<Button>(R.id.miniPlayerLerLivro)

        val iconePlayPause = if (state.isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play

        nomeView.text = state.trackName
        playPauseMini.setImageResource(iconePlayPause)
        playPauseGrande.setImageResource(iconePlayPause)
        marcarVelocidade(root, state.speed)
        if (playerExpanded) root.atualizarPrevisaoMiniPlayer(state)

        seekBar.max      = state.duration
        seekBar.progress = state.currentPosition
        // Erro de playback (P1): o mini-player mostra a falha no lugar do tempo, em vez de
        // parecer só "pausado" — o botão de play vira "tentar de novo".
        tempoView.text   = state.erroMensagem
            ?: "${formatarTempo(state.currentPosition)} / ${formatarTempo(state.duration)}"
        ViewCompat.setStateDescription(seekBar, "${formatarTempo(state.currentPosition)} / ${formatarTempo(state.duration)}")

        val livroVinculado =
            com.jonjonesbr.audiobookgen.data.LinkedBookStore.textoVinculado(this, state.caminho)
        btnLerLivro?.visibility = if (livroVinculado != null) View.VISIBLE else View.GONE
        root.findViewById<Button>(R.id.miniPlayerCapitulos)?.visibility =
            if (state.temCapitulos) View.VISIBLE else View.GONE
    }

    protected fun configurarMiniPlayerBotoes() {
        try {
            val root = findViewById<View>(R.id.miniPlayerRoot) ?: return
            // T6.1 (edge-to-edge): mini-player é ancorado na base da tela em várias telas
            // (via <include>) — sem isso, o conteúdo expandido fica atrás da barra de gestos.
            // Só a sobreposição: nas telas com fitsSystemWindows o pai já o põe acima da barra (0);
            // no Leitor a raiz é um CoordinatorLayout, que não desconta a barra (rb-67/5).
            root.aplicarPaddingInferiorSoNaSobreposicao()

            root.findViewById<ImageButton?>(R.id.miniPlayerPlayPause)?.setOnClickListener {
                playerService?.alternarPlayPause()
            }
            root.findViewById<ImageButton?>(R.id.miniPlayerPlayPauseGrande)?.setOnClickListener {
                playerService?.alternarPlayPause()
            }
            root.findViewById<ImageButton?>(R.id.miniPlayerExpandir)?.setOnClickListener {
                toggleExpandido(root)
            }
            root.findViewById<View?>(R.id.miniPlayerBar)?.setOnClickListener {
                toggleExpandido(root)
            }
            root.findViewById<Button?>(R.id.miniPlayerRecuar)?.apply {
                text = this@BasePlayerActivity.getString(R.string.mini_player_recuar)
                setTextColor(ContextCompat.getColor(this@BasePlayerActivity, R.color.color_on_surface))
                setOnClickListener { playerService?.seekRelativo(-REWIND_MS) }
            }
            root.findViewById<Button?>(R.id.miniPlayerAvancar)?.apply {
                text = this@BasePlayerActivity.getString(R.string.mini_player_avancar)
                setTextColor(ContextCompat.getColor(this@BasePlayerActivity, R.color.color_on_surface))
                setOnClickListener { playerService?.seekRelativo(REWIND_MS) }
            }
            root.findViewById<ImageButton?>(R.id.miniPlayerFechar)?.setOnClickListener {
                playerService?.fecharPlayer()
            }

            root.findViewById<android.widget.Button?>(R.id.miniPlayerSleepTimer)?.setOnClickListener {
                mostrarDialogoSleepTimerMiniPlayer()
            }
            root.findViewById<Button?>(R.id.miniPlayerLerLivro)?.setOnClickListener {
                abrirLivroVinculado()
            }
            root.findViewById<Button?>(R.id.miniPlayerCapitulos)?.setOnClickListener {
                mostrarTocCapitulos()
            }

            configurarIndicadorGuiado(root)

            val seekBar = root.findViewById<SeekBar?>(R.id.miniPlayerSeek)
            seekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    ViewCompat.setStateDescription(sb, "${formatarTempo(p)} / ${formatarTempo(sb.max)}")
                    if (fromUser) playerService?.seek(p, true)
                }
                override fun onStartTrackingTouch(sb: SeekBar)  { playerService?.seek(sb.progress, true)  }
                override fun onStopTrackingTouch(sb: SeekBar)   { playerService?.seek(sb.progress, false) }
            })

            botoesVelocidade.forEach { (id, vel) ->
                root.findViewById<Button>(id)?.apply {
                    text = rotuloVelocidade(vel)
                    setTextColor(ContextCompat.getColor(this@BasePlayerActivity, R.color.color_on_surface))
                    setOnClickListener { playerService?.aplicarVelocidade(vel) }
                }
            }
        } catch (e: Exception) {
            Log.w("BasePlayerActivity", "Mini-player não disponível neste layout", e)
        }
    }

    /** Destaca (negrito, cor de destaque, estado "atual" para o TalkBack) o botão da velocidade em uso. */
    private fun marcarVelocidade(root: View, velocidade: Float) {
        if (velocidadeMarcada == velocidade) return
        velocidadeMarcada = velocidade
        botoesVelocidade.forEach { (id, vel) ->
            val botao = root.findViewById<Button?>(id) ?: return@forEach
            val ativa = abs(vel - velocidade) < TOLERANCIA_VELOCIDADE
            val base = tipografiaDosBotoesVelocidade.getOrPut(id) { botao.typeface }
            botao.typeface = Typeface.create(base, if (ativa) Typeface.BOLD else Typeface.NORMAL)
            botao.setTextColor(
                ContextCompat.getColor(this, if (ativa) R.color.color_primary else R.color.color_on_surface)
            )
            ViewCompat.setStateDescription(botao, if (ativa) getString(R.string.mini_player_vel_atual) else null)
        }
    }

    /** Indicador de leitura guiada (some na ReaderActivity, que tem sua própria barra). */
    private fun configurarIndicadorGuiado(root: View) {
        root.findViewById<View?>(R.id.guidedIndicatorBar)?.setOnClickListener {
            abrirLeituraGuiada()
        }
        root.findViewById<ImageButton?>(R.id.guidedIndicatorPlayPause)?.setOnClickListener {
            val m = GuidedPlaybackBridge.manager
            if (m?.state?.value?.isPlaying == true) {
                GuidedPlaybackBridge.cancelarRetomadaAutomatica()
                m.pause()
            } else {
                m?.resume()
            }
        }
        // Mesmo efeito do "Parar" da notificação: a barra e a notificação somem; o leitor guarda onde parou.
        root.findViewById<ImageButton?>(R.id.guidedIndicatorFechar)?.setOnClickListener {
            GuidedPlaybackBridge.cancelarRetomadaAutomatica()
            GuidedPlaybackBridge.manager?.stop()
        }
        observarIndicadorGuided()
    }

    /** Telas com sua própria UI de leitura guiada (ReaderActivity) sobrescrevem para false. */
    protected open fun mostrarIndicadorGuided(): Boolean = true

    /**
     * Telas que já mostram o livro [caminho] com os próprios controles (o cartão "Continuar" da Biblioteca)
     * escondem o indicador para não repetir o mesmo livro com dois botões de tocar.
     */
    protected open fun livroJaNaTela(caminho: String): Boolean = false

    /** Recalcula o indicador quando o que a tela mostra muda (ex.: outro livro no cartão "Continuar"). */
    protected fun reavaliarIndicadorGuided() = atualizarIndicadorGuided(GuidedPlaybackBridge.activeState.value)

    private fun observarIndicadorGuided() {
        if (!mostrarIndicadorGuided()) return
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                GuidedPlaybackBridge.activeState.collect { st -> atualizarIndicadorGuided(st) }
            }
        }
    }

    private fun atualizarIndicadorGuided(st: GuidedState?) {
        val root = findViewById<View>(R.id.miniPlayerRoot) ?: return
        val bar = root.findViewById<View>(R.id.guidedIndicatorBar) ?: return
        guidedAtivo = st != null && mostrarIndicadorGuided() && !livroJaNaTela(GuidedPlaybackBridge.caminhoArquivo)
        bar.visibility = if (guidedAtivo) View.VISIBLE else View.GONE
        if (guidedAtivo && st != null) {
            root.findViewById<TextView>(R.id.guidedIndicatorText)?.text =
                getString(
                    R.string.guided_reading_indicator_paragrafo,
                    GuidedPlaybackBridge.trackName(getString(R.string.btn_leitura_guiada)),
                    st.index + 1
                )
            root.findViewById<ImageButton>(R.id.guidedIndicatorPlayPause)?.setImageResource(
                if (st.isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play
            )
        }
        atualizarRootVisivel(root)
    }

    private fun abrirLeituraGuiada() {
        val caminho = GuidedPlaybackBridge.caminhoArquivo
        if (caminho.isEmpty()) return
        startActivity(
            Intent(this, ReaderActivity::class.java)
                .putExtra(ReaderActivity.EXTRA_CAMINHO, caminho)
        )
    }

    /** Abre o livro-texto vinculado ao audiobook atual — ponte de UI player→leitor (Fase 5, item 2). */
    private fun abrirLivroVinculado() {
        val caminhoMp3 = playerService?.state?.value?.caminho ?: return
        val caminhoTexto =
            com.jonjonesbr.audiobookgen.data.LinkedBookStore.textoVinculado(this, caminhoMp3) ?: return
        startActivity(
            Intent(this, ReaderActivity::class.java)
                .putExtra(ReaderActivity.EXTRA_CAMINHO, caminhoTexto)
        )
    }

    /** Sumário tocável de capítulos do audiobook atual (timestamps do MP3). Abre o capítulo
     *  tocado via seek — mesmo mecanismo dos botões recuar/avançar por capítulo. */
    private fun mostrarTocCapitulos() {
        val service = playerService ?: return
        val state = service.state.value
        if (state.capitulos.isEmpty()) return

        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_capitulos, null)
        dialog.setContentView(view)
        dialog.abrirExpandida()
        dialog.manterAcimaDaBarraDeNavegacao(view)

        val posicao = state.currentPosition.toLong()
        val ativo = state.capitulos.indexOfLast { posicao >= it.inicioMs }.coerceAtLeast(0)
        val adapter = CapituloAudioTocAdapter(state.capitulos, ativo) { indice ->
            dialog.dismiss()
            service.seek(state.capitulos[indice].inicioMs.toInt(), false)
        }
        view.findViewById<RecyclerView>(R.id.rvCapitulosToc).apply {
            layoutManager = LinearLayoutManager(this@BasePlayerActivity)
            this.adapter = adapter
        }
        dialog.show()
    }

    private fun mostrarDialogoSleepTimerMiniPlayer() {
        val caminho = playerService?.state?.value?.caminho ?: return
        SleepTimerDialog.show(this, aoArmar = { playerService?.soneca?.guardarInicio() }) {
            val servico = playerService ?: return@show null
            val inicio = servico.soneca.inicio() ?: return@show null
            RetornoSoneca(formatarTempo(inicio.toInt())) {
                val atual = playerService?.state?.value
                if (atual?.caminho == caminho && playerService?.soneca?.inicio() == inicio) {
                    playerService?.iniciar(caminho, atual.trackName, inicio)
                }
            }
        }
    }

    private fun toggleExpandido(root: View, forcarExpandido: Boolean? = null) {
        val expanded = root.findViewById<View>(R.id.miniPlayerExpanded)
        playerExpanded = forcarExpandido ?: !playerExpanded
        expanded.visibility = if (playerExpanded) View.VISIBLE else View.GONE
        // Em pausa pode não chegar outra emissão ao abrir o painel.
        if (playerExpanded) playerService?.state?.value?.let { root.atualizarPrevisaoMiniPlayer(it) }
        atualizarBotoesDaBarra(root)
    }

    /**
     * Botões da barra de cima seguem o estado. O de tocar some enquanto o player está expandido: o botão grande
     * do meio faz o mesmo, então ficam dois play só quando recolhido (P1). O de expandir tem ícone, descrição e
     * dica que dizem o que o toque faz (a11y-8), para o TalkBack.
     * Na criação o layout já está recolhido, igual a playerExpanded = false.
     */
    private fun atualizarBotoesDaBarra(root: View) {
        root.findViewById<View?>(R.id.miniPlayerPlayPause)?.visibility =
            if (playerExpanded) View.GONE else View.VISIBLE
        val btnExpandir = root.findViewById<ImageButton?>(R.id.miniPlayerExpandir) ?: return
        btnExpandir.setImageResource(
            if (playerExpanded) android.R.drawable.arrow_down_float
            else android.R.drawable.arrow_up_float
        )
        val descricao = getString(if (playerExpanded) R.string.cd_recolher_player else R.string.cd_expandir_player)
        // Só atribui quando muda: esta função roda a cada emissão do estado do serviço.
        if (btnExpandir.contentDescription?.toString() != descricao) {
            btnExpandir.contentDescription = descricao
            btnExpandir.tooltipText = descricao
        }
    }

    /** Botões de velocidade do mini-player e o valor de cada um. */
    private val botoesVelocidade: List<Pair<Int, Float>> = listOf(
        R.id.miniPlayerVel075 to VELOCIDADE_075,
        R.id.miniPlayerVel100 to VELOCIDADE_100,
        R.id.miniPlayerVel125 to VELOCIDADE_125,
        R.id.miniPlayerVel150 to VELOCIDADE_150,
        R.id.miniPlayerVel200 to VELOCIDADE_200
    )

    companion object {
        private const val VELOCIDADE_075 = 0.75f
        private const val VELOCIDADE_100 = 1.0f
        private const val VELOCIDADE_125 = 1.25f
        private const val VELOCIDADE_150 = 1.5f
        private const val VELOCIDADE_200 = 2.0f
        // Velocidade que o serviço devolve pode vir com erro de ponto flutuante: menos que isto é o mesmo botão.
        private const val TOLERANCIA_VELOCIDADE = 0.001f
        private const val REWIND_MS = 15_000
    }
}
