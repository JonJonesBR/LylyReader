package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.marcarComoBotao
import com.jonjonesbr.audiobookgen.util.expandirEmPaisagem
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.util.valePerguntarPorCapitulo
import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import java.io.File

/**
 * Retorno do leitor com seleção/edições, bottom sheet de ações e diálogo de exclusão de
 * ocorrências — extraído de [ReaderActivity] pra reduzir o tamanho do arquivo (T2.2).
 * Padrão do projeto: activity + viewModel + callbacks no construtor, sem acessar campos da
 * Activity.
 */
class ReaderRetornoController(
    private val activity: AppCompatActivity,
    private val viewModel: ReaderViewModel,
    private val callbacks: Callbacks,
    /** "Ler sem áudio": o menu de ações esconde tudo que converte, toca ou configura voz. */
    private val somenteLeitura: Boolean = false,
) {
    var trocandoModo = false
        private set

    private fun pontoDeTroca() = com.jonjonesbr.audiobookgen.domain.InicioGuiadoExplicito.pontoDeTroca(
        callbacks.manager()?.state?.value?.index, callbacks.primeiroVisivel(), callbacks.total()
    )

    private fun prepararTroca(indice: Int): List<String> {
        val manager = callbacks.manager()
        val fila = manager?.filaSequencia?.toList()
            ?: activity.intent.getStringArrayListExtra(ReaderActivity.EXTRA_FILA_SEQUENCIA).orEmpty()
        trocandoModo = true
        manager?.stop()
        com.jonjonesbr.audiobookgen.data.AppPrefs(activity).salvarPosicaoLeitura(
            callbacks.obterCaminhoArquivo(), indice, callbacks.total()
        )
        return fila
    }

    private val folhaDoParagrafo = FolhaDoParagrafo(
        activity,
        viewModel,
        FolhaDoParagrafo.Callbacks(
            obterCaminhoArquivo = { callbacks.obterCaminhoArquivo() },
            ouvirDaqui = { indice -> trocarModo(indice) },
            marcacoes = { callbacks.marcacoes() },
            abrirPronuncia = { callbacks.onAbrirPronuncia() },
            abrirPronunciaDaPalavra = callbacks.onAbrirPronunciaDaPalavra,
        ),
    )

    /** Toque curto no "Ler sem áudio": folha de ações do parágrafo; com seleção ou edição, o toque segue como antes. */
    fun toqueSilencioso(indice: Int) {
        val estado = viewModel.uiState.value
        if (estado.selecaoInicio != null || estado.modoEdicao || estado.mostrandoAlteracoes) {
            viewModel.onParagrafoToque(indice)
            return
        }
        folhaDoParagrafo.mostrar(indice)
    }

    private fun trocarModo(indice: Int) {
        if (activity.isFinishing || salvandoEdicoes) return
        aplicarEdicoesPendentes()
        if (viewModel.uiState.value.temEdicoes) {
            val aviso = if (somenteLeitura) R.string.guia_edicoes_pendentes else R.string.leitor_salvar_edicoes
            Toast.makeText(activity, aviso, Toast.LENGTH_LONG).show()
            return
        }
        val fila = prepararTroca(indice)
        val pedido = android.content.Intent(activity, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, callbacks.obterCaminhoArquivo())
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, !somenteLeitura)
        if (fila.isNotEmpty()) pedido.putStringArrayListExtra(ReaderActivity.EXTRA_FILA_SEQUENCIA, ArrayList(fila))
        if (somenteLeitura) {
            pedido.putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, true)
                .putExtra(EXTRA_INICIO_EXPLICITO, indice)
        }
        // ReaderActivity é singleTop. Encerra a instância atual antes de abrir o outro modo.
        activity.finish()
        activity.startActivity(pedido)
    }

    private val dialogos = DialogosAbertos(activity)
    private fun androidx.appcompat.app.AlertDialog.Builder.exibir(): androidx.appcompat.app.AlertDialog = dialogos.mostrar(this)

    /**
     * Liga enquanto o texto editado está sendo importado como novo livro: um segundo "voltar" não pergunta de novo
     * nem salva em duplicata.
     */
    private var salvandoEdicoes = false

    data class Callbacks(
        val obterCaminhoArquivo: () -> String,
        val obterCapitulosSelecionados: () -> Set<Int>,
        val consumirEdicoesAdapter: () -> Map<Int, String>,
        val onRegistrarTrechoTemp: (arquivo: File) -> Unit,
        val onExportarTextoLimpo: () -> Unit,
        val onExportarCapitulosPasta: () -> Unit,
        val onCompartilharTrecho: () -> Unit,
        val onBaixarCapitulo: () -> Unit,
        val onBaixarLivro: () -> Unit,
        val onOuvirAudiobook: () -> Unit,
        val onConfigurarVozesPersonagens: () -> Unit,
        val onAbrirMarcacoes: () -> Unit,
        val manager: () -> com.jonjonesbr.audiobookgen.service.GuidedPlayerManager?,
        val primeiroVisivel: () -> Int?,
        val total: () -> Int,
        val onAbrirPronuncia: () -> Unit,
        val onAbrirPronunciaDaPalavra: (palavra: String, frase: String?) -> Unit = { _, _ -> },
        val onAbrirAparencia: () -> Unit,
        val onAbrirSleepTimer: () -> Unit,
        /** Clona uma voz para este livro; a voz pronta vai para o [aoEscolherVoz] do painel "Voz e velocidade". */
        val onClonarVoz: ((aoEscolherVoz: (VoiceOption) -> Unit) -> Unit) = { _ -> },
        val onPerfilDoLivroMudou: () -> Unit = {},
        /** Gera o audiobook dos capítulos marcados em ⋮ › Capítulos. */
        val onGerarCapitulosMarcados: () -> Unit = {},
        /** Pré-carregar capítulo (rb-25); some no Ler sem áudio com o grupo de voz. */
        val onPrepararCapitulo: () -> Unit = {},
        /** Checagem de conectividade antes de converter (rb-30): só chama [prosseguir] quando pode seguir. */
        val verificarConectividade: (prosseguir: () -> Unit) -> Unit = { it() },
        /** Marcador e destaque por parágrafo, da folha do toque no "Ler sem áudio". */
        val marcacoes: () -> AcoesDeMarcacao = { AcoesDeMarcacao() },
    )

    fun retornarComSelecao() {
        aplicarEdicoesPendentes()
        val state = viewModel.uiState.value
        val texto = viewModel.textoEfetivo() ?: return
        val trechoTexto = when {
            callbacks.obterCapitulosSelecionados().isNotEmpty() -> {
                callbacks.obterCapitulosSelecionados().sorted()
                    .mapNotNull { texto.capitulos.getOrNull(it) }
                    .flatMap { cap ->
                        texto.paragrafos.subList(
                            cap.indiceParagrafoInicio.coerceAtLeast(0),
                            (cap.indiceParagrafoFim + 1).coerceAtMost(texto.paragrafos.size)
                        )
                    }
                    .joinToString("\n\n") { it.texto }
            }
            state.selecaoInicio != null -> {
                val inicio = state.selecaoInicio
                val fim = state.selecaoFim ?: inicio
                textoDosParagrafos(texto.paragrafos, inicio, fim) ?: return
            }
            // Sem seleção nenhuma = FAB no estado "Converter para áudio" (livro inteiro),
            // não "Converter seleção" — era aqui que o clique não fazia nada.
            else -> texto.paragrafos.joinToString("\n\n") { it.texto }
        }

        salvarTextoTemporario(trechoTexto, ReaderActivity.ACAO_CONVERTER)
    }

    /** FAB de conversão (só com capítulos marcados, ver estadoDosFabs): passa pela checagem de conectividade. */
    fun gerarAudioDaSelecao() {
        callbacks.verificarConectividade { retornarComSelecao() }
    }

    /**
     * Botão "Gerar áudio" da barra de seleção de vários parágrafos (rb-30): o trecho dos parágrafos marcados.
     * Ignora os capítulos marcados. O texto é lido só ao prosseguir, depois da checagem.
     */
    fun gerarAudioDosParagrafos() {
        callbacks.verificarConectividade { converterParagrafosSelecionados() }
    }

    private fun converterParagrafosSelecionados() {
        aplicarEdicoesPendentes()
        val state = viewModel.uiState.value
        val texto = viewModel.textoEfetivo()
        val inicio = state.selecaoInicio
        val trecho = if (texto != null && inicio != null) {
            textoDosParagrafos(texto.paragrafos, inicio, state.selecaoFim ?: inicio)
        } else {
            null
        }
        if (trecho != null) salvarTextoTemporario(trecho, ReaderActivity.ACAO_CONVERTER)
    }

    /** "Gerar áudio" do menu da seleção de texto (rb-30): o trecho marcado dentro do parágrafo, pela checagem. */
    fun gerarAudioDoTrecho(trecho: String) {
        if (trecho.isBlank()) return
        callbacks.verificarConectividade { salvarTextoTemporario(trecho, ReaderActivity.ACAO_CONVERTER) }
    }

    /**
     * Retorno do estado de ERRO do leitor (a extração de texto falhou e não há
     * [com.jonjonesbr.audiobookgen.domain.TextoExtraido] pra devolver): envia o arquivo ORIGINAL
     * pra MainActivity converter pelo pipeline tolerante (processar_arquivo), que não exige
     * estrutura de capítulos. MainActivity trata via [ReaderActivity.ACAO_CONVERTER_SEM_ESTRUTURA].
     *
     * Valida que o arquivo ainda existe: se sumiu, volta com CANCELED + aviso visível — a
     * MainActivity ignora silenciosamente EXTRA_TRECHO_PATH inexistente, então devolver um path
     * morto seria um dead end silencioso.
     */
    fun retornarConvertendoOriginalSemEstrutura() {
        val caminho = callbacks.obterCaminhoArquivo()
        if (caminho.isEmpty() || !File(caminho).exists()) {
            Toast.makeText(
                activity, R.string.toast_arquivo_nao_disponivel, Toast.LENGTH_LONG
            ).show()
            activity.setResult(android.app.Activity.RESULT_CANCELED)
            activity.finish()
            return
        }
        finalizarComResultado(caminho, File(caminho).name, ReaderActivity.ACAO_CONVERTER_SEM_ESTRUTURA)
    }

    /**
     * Botão voltar (gesto e seta ←). Com modo edição, diferenças ou seleção de parágrafos ativos, só sai
     * desse modo (ou limpa a seleção), igual ao "Concluir" da barra. Fora deles, com edições, pergunta antes
     * de sair; sem edições, fecha direto.
     */
    fun voltar() {
        if (salvandoEdicoes) return
        val state = viewModel.uiState.value
        if (state.modoEdicao || state.mostrandoAlteracoes || state.selecaoInicio != null) {
            concluirModoEspecial()
            return
        }
        aplicarEdicoesPendentes()
        val texto = viewModel.textoEfetivo()
        if (!viewModel.uiState.value.temEdicoes || texto == null) {
            fecharSemSalvar()
            return
        }
        perguntarAntesDeSair(texto)
    }

    /**
     * "Concluir" da barra de modo: sai da edição (aplicando as alterações pendentes) ou da tela de diferenças. Sem
     * nenhum dos dois, o voltar chega aqui para limpar a seleção de parágrafos.
     */
    fun concluirModoEspecial() {
        val state = viewModel.uiState.value
        when {
            state.modoEdicao -> {
                aplicarEdicoesPendentes()
                viewModel.desativarModoEdicao()
            }
            state.mostrandoAlteracoes -> viewModel.toggleMostrarAlteracoes()
            else -> viewModel.limparSelecao()
        }
    }

    /** Saída com edições fora dos modos: salvar como novo livro, descartar ou continuar lendo (só fecha o diálogo). */
    private fun perguntarAntesDeSair(texto: TextoExtraido) {
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.sair_edicoes_titulo)
            .setMessage(R.string.sair_edicoes_msg)
            .setPositiveButton(R.string.sair_edicoes_salvar_novo) { _, _ -> salvarEdicoesComoNovoLivro(texto) }
            .setNegativeButton(R.string.sair_edicoes_descartar) { _, _ -> fecharSemSalvar() }
            .setNeutralButton(R.string.sair_edicoes_continuar, null)
            .exibir()
    }

    /** Devolve o texto editado como `<nome>_editado` (ACAO_MANTER_EDICOES), que vira um novo livro da biblioteca. */
    private fun salvarEdicoesComoNovoLivro(texto: TextoExtraido) {
        val nomeBase = File(callbacks.obterCaminhoArquivo()).nameWithoutExtension.removeSuffix("_editado")
        salvarTextoTemporario(
            texto.paragrafos.joinToString("\n\n") { it.texto },
            ReaderActivity.ACAO_MANTER_EDICOES,
            "${nomeBase}_editado.txt"
        )
    }

    /** Fecha o leitor sem devolver nada (RESULT_CANCELED). */
    private fun fecharSemSalvar() {
        activity.setResult(android.app.Activity.RESULT_CANCELED)
        activity.finish()
    }

    /** Liga um item do menu: fecha o menu e executa [acao]. */
    private fun android.view.View.item(
        id: Int,
        dialog: com.google.android.material.bottomsheet.BottomSheetDialog,
        acao: () -> Unit
    ) {
        findViewById<android.view.View>(id).setOnClickListener {
            dialog.dismiss()
            acao()
        }
    }

    /** Grupos "Leitura" e "Voz e pronúncia". */
    private fun configurarItensLeituraEVoz(
        dialog: com.google.android.material.bottomsheet.BottomSheetDialog,
        view: android.view.View
    ) {
        view.item(R.id.itemAcaoMarcacoes, dialog) { callbacks.onAbrirMarcacoes() }
        view.item(R.id.itemAcaoSleepTimer, dialog) { callbacks.onAbrirSleepTimer() }
        view.item(R.id.itemAcaoAparencia, dialog) { callbacks.onAbrirAparencia() }
        view.item(R.id.itemAcaoConfigLivro, dialog) {
            ConfigLivroDialog.mostrar(
                activity, callbacks.obterCaminhoArquivo(), callbacks.onClonarVoz, callbacks.onPerfilDoLivroMudou
            )
        }
        view.findViewById<android.widget.TextView>(R.id.tvAcaoPrepararCapitulo).text =
            rotuloDoPreparo(activity, activity.getString(R.string.prerender_confirm_title))
        view.item(R.id.itemAcaoPrepararCapitulo, dialog) { callbacks.onPrepararCapitulo() }
        view.item(R.id.itemAcaoVozesPersonagens, dialog) { callbacks.onConfigurarVozesPersonagens() }
        view.item(R.id.itemAcaoPronuncia, dialog) { callbacks.onAbrirPronuncia() }
    }

    /** Grupos "Audiobook" e "Mais opções" (texto e arquivo). */
    private fun configurarItensAudiobookEMais(
        dialog: com.google.android.material.bottomsheet.BottomSheetDialog,
        view: android.view.View
    ) {
        view.item(R.id.itemAcaoGerarAudiobook, dialog) { mostrarDialogoGerarAudiobook() }
        val itemOuvirAudiobook = view.findViewById<android.view.View>(R.id.itemAcaoOuvirAudiobook)
        val mp3Vinculado =
            com.jonjonesbr.audiobookgen.data.LinkedBookStore.mp3Vinculado(activity, callbacks.obterCaminhoArquivo())
        itemOuvirAudiobook.visibility =
            if (mp3Vinculado != null && File(mp3Vinculado).exists()) View.VISIBLE else View.GONE
        view.item(R.id.itemAcaoOuvirAudiobook, dialog) { callbacks.onOuvirAudiobook() }

        val grupoMais = view.findViewById<android.view.View>(R.id.grupoAcoesMais)
        val setaMais = view.findViewById<android.view.View>(R.id.ivAcoesMaisOpcoes)
        val cabecalhoMais = view.findViewById<android.view.View>(R.id.itemAcaoMaisOpcoes)
        fun mostrarMais(aberto: Boolean) {
            grupoMais.visibility = if (aberto) View.VISIBLE else View.GONE
            setaMais.rotation = if (aberto) SETA_ABERTA else SETA_FECHADA
            androidx.core.view.ViewCompat.setStateDescription(
                cabecalhoMais,
                activity.getString(if (aberto) R.string.cd_section_expanded else R.string.cd_section_collapsed)
            )
        }
        mostrarMais(false)
        cabecalhoMais.setOnClickListener { mostrarMais(grupoMais.visibility != View.VISIBLE) }

        view.item(R.id.itemAcaoEditar, dialog) { viewModel.ativarModoEdicao() }
        view.item(R.id.itemAcaoExcluirPalavras, dialog) { mostrarDialogoExcluirOcorrencias() }
        view.item(R.id.itemAcaoRefazerLimpeza, dialog) { refazerLimpeza() }
        view.item(R.id.itemAcaoExportar, dialog) { mostrarDialogoExportarTexto() }
        view.item(R.id.itemAcaoCompartilharTrecho, dialog) { callbacks.onCompartilharTrecho() }
    }

    /**
     * Menu de ações do leitor: uma lista agrupada (Leitura, Voz e pronúncia, Audiobook) e "Mais opções"
     * fechado. Antes eram 3 abas com 19 itens, alguns repetidos.
     */
    fun mostrarBottomSheetAcoes() {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(activity)
        val view = activity.layoutInflater.inflate(R.layout.bottom_sheet_acoes_reader, null)
        dialog.setContentView(view)
        dialog.expandirEmPaisagem()
        dialog.manterAcimaDaBarraDeNavegacao(view)
        itensAcaoClicaveis.forEach { view.findViewById<android.view.View>(it).marcarComoBotao() }

        configurarItensLeituraEVoz(dialog, view)
        configurarItensAudiobookEMais(dialog, view)
        view.item(R.id.itemAcaoAjuda, dialog) {
            com.jonjonesbr.audiobookgen.ui.HelpActivity.start(
                activity,
                com.jonjonesbr.audiobookgen.ui.HelpTopico.LEITOR
            )
        }

        val alternar = view.findViewById<android.widget.TextView>(R.id.itemAcaoIniciarGuiada)
        alternar.visibility = View.VISIBLE
        alternar.marcarComoBotao()
        view.item(R.id.itemAcaoIniciarGuiada, dialog) { pontoDeTroca()?.let(::trocarModo) }
        if (!somenteLeitura) {
            alternar.setText(R.string.leitor_continuar_silencioso)
            alternar.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_nav_livros, 0, 0, 0)
        } else {
            // Ações que exigem o leitor com áudio ficam ocultas até a transição.
            listOf(R.id.grupoAcoesVoz, R.id.grupoAcoesAudiobook, R.id.itemAcaoSleepTimer)
                .forEach { view.findViewById<android.view.View>(it).visibility = View.GONE }
        }

        dialog.show()
    }

    /**
     * A limpeza recomeça do texto original: com edições manuais (ou palavras excluídas) feitas depois da
     * primeira limpeza, elas se perdem. Nesse caso pergunta antes, em vez de descartar sem avisar.
     */
    private fun refazerLimpeza() {
        aplicarEdicoesPendentes()
        val formato = File(callbacks.obterCaminhoArquivo()).extension.lowercase()
        val state = viewModel.uiState.value
        if (!state.temEdicoes || state.textoOriginalBruto == null) {
            viewModel.executarLimpeza(formato)
            return
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.refazer_limpeza_confirma_titulo)
            .setMessage(R.string.refazer_limpeza_confirma_msg)
            .setPositiveButton(R.string.refazer_limpeza_confirma_ok) { _, _ -> viewModel.executarLimpeza(formato) }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    /**
     * "Gerar audiobook": o livro inteiro, só o capítulo em leitura ou, se houver, os capítulos marcados em
     * ⋮ › Capítulos (antes os marcados só tinham o botão sobre o texto, que some com a leitura guiada aberta).
     * Com um capítulo só, não pergunta: vai direto ao livro inteiro.
     */
    private fun mostrarDialogoGerarAudiobook() {
        val texto = viewModel.textoEfetivo() ?: return
        val capitulo = texto.capitulos.getOrNull(viewModel.uiState.value.capituloAtivo)
        val marcados = callbacks.obterCapitulosSelecionados().size
        if (marcados == 0 && (capitulo == null || !valePerguntarPorCapitulo(texto.capitulos.size))) {
            callbacks.onBaixarLivro()
            return
        }
        val opcoes = buildList<Pair<String, () -> Unit>> {
            if (marcados > 0) {
                add(
                    activity.resources.getQuantityString(R.plurals.gerar_audiobook_marcados, marcados, marcados) to
                        callbacks.onGerarCapitulosMarcados
                )
            }
            add(activity.getString(R.string.gerar_audiobook_livro) to callbacks.onBaixarLivro)
            if (capitulo != null) {
                val titulo = com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos.tituloLimpo(capitulo.titulo)
                add(activity.getString(R.string.gerar_audiobook_capitulo, titulo) to callbacks.onBaixarCapitulo)
            }
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.gerar_audiobook_titulo)
            .setItems(opcoes.map { it.first }.toTypedArray()) { _, which -> opcoes[which].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    /**
     * "Exportar texto": um arquivo só ou um por capítulo. Sem capítulos para separar, exporta o arquivo único direto.
     */
    private fun mostrarDialogoExportarTexto() {
        val texto = viewModel.textoEfetivo()
        if (!valePerguntarPorCapitulo(texto?.capitulos?.size ?: 0)) {
            callbacks.onExportarTextoLimpo()
            return
        }
        val opcoes = arrayOf(
            activity.getString(R.string.exportar_arquivo_unico),
            activity.getString(R.string.exportar_por_capitulo)
        )
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.exportar_texto_titulo)
            .setItems(opcoes) { _, which ->
                if (which == 0) callbacks.onExportarTextoLimpo() else callbacks.onExportarCapitulosPasta()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    /** Todos os itens clicáveis do bottom sheet de ações: contêineres que o TalkBack anuncia como botão. */
    private val itensAcaoClicaveis = listOf(
        R.id.itemAcaoMarcacoes, R.id.itemAcaoSleepTimer, R.id.itemAcaoAparencia, R.id.itemAcaoConfigLivro,
        R.id.itemAcaoPrepararCapitulo, R.id.itemAcaoVozesPersonagens, R.id.itemAcaoPronuncia,
        R.id.itemAcaoGerarAudiobook,
        R.id.itemAcaoOuvirAudiobook, R.id.itemAcaoMaisOpcoes, R.id.itemAcaoEditar, R.id.itemAcaoExcluirPalavras,
        R.id.itemAcaoRefazerLimpeza, R.id.itemAcaoExportar, R.id.itemAcaoCompartilharTrecho, R.id.itemAcaoAjuda,
    )

    private fun mostrarDialogoExcluirOcorrencias() {
        val campo = EditText(activity).apply {
            hint = activity.getString(R.string.exclude_occurrences_hint)
            setSingleLine(false)
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(R.string.exclude_occurrences_title)
            .setMessage(R.string.exclude_occurrences_message)
            .setView(campo)
            .setPositiveButton(R.string.exclude_occurrences_confirm) { _, _ ->
                aplicarEdicoesPendentes()
                viewModel.excluirOcorrencias(campo.text.toString())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    /** Só devolve o resultado após a gravação completa. Bloqueia cliques repetidos enquanto salva. */
    private fun salvarTextoTemporario(
        texto: String,
        acaoRetorno: String,
        nomeExibicao: String = "reader_selection.txt"
    ) {
        if (salvandoEdicoes) return
        salvandoEdicoes = true
        activity.lifecycleScope.launch {
            val arquivo = File(activity.cacheDir, "reader_selection_${System.currentTimeMillis()}.txt")
            try {
                withContext(Dispatchers.IO) { arquivo.writeText(texto, Charsets.UTF_8) }
                callbacks.onRegistrarTrechoTemp(arquivo)
                finalizarComResultado(arquivo.absolutePath, nomeExibicao, acaoRetorno)
            } catch (e: java.io.IOException) {
                salvandoEdicoes = false
                Log.w("ReaderActivity", "Erro ao salvar seleção", e)
                Toast.makeText(activity, R.string.toast_save_selection_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Devolve [trechoPath]/[trechoNome]/[acaoRetorno] pra quem abriu o leitor. Se o leitor foi
     * aberto esperando um ActivityResult (ver [ReaderActivity.EXTRA_ABERTO_PARA_RESULTADO]),
     * `setResult` normal — o launcher em MainActivity está ouvindo. Caso contrário (leitor
     * aberto por notificação/mini-player/"Continuar Lendo", via `startActivity` simples), não
     * há ninguém esperando um ActivityResult — reabre a MainActivity com a MESMA ação pendente
     * nos extras do Intent (mesmo padrão de `processarNotificacaoAudiobook`) em vez de perder o
     * resultado em silêncio, que era o bug real: o usuário tocava "Converter" e o leitor só
     * fechava, sem converter nada e sem nenhum aviso.
     */
    private fun finalizarComResultado(trechoPath: String, trechoNome: String?, acaoRetorno: String) {
        val caminhoDoLivro = callbacks.obterCaminhoArquivo()
        if (acaoRetorno == ReaderActivity.ACAO_MANTER_EDICOES) {
            guardarEdicoesComoLivro(trechoPath, trechoNome)
            return
        }
        // Converter: vai direto para a tela Conversões, com a voz/velocidade/tom do livro (antes caía na tela antiga, que usava
        // só as preferências globais). Texto inteiro = vincula o MP3 ao livro; trecho = não vincula.
        val nomeLivro = File(caminhoDoLivro).nameWithoutExtension
        val inteiro = trechoNome == null || trechoPath == caminhoDoLivro
        activity.startActivity(
            Intent(activity, ConversoesActivity::class.java)
                .putExtra(ConversoesActivity.EXTRA_ARQUIVO, trechoPath)
                .putExtra(ConversoesActivity.EXTRA_LIVRO_CAMINHO, caminhoDoLivro)
                .putExtra(ConversoesActivity.EXTRA_LIVRO_INTEIRO, inteiro)
                .putExtra(ConversoesActivity.EXTRA_NOME, if (inteiro) nomeLivro else "$nomeLivro - trecho")
                .putExtra(ConversoesActivity.EXTRA_TITULO, nomeLivro)
        )
        activity.finish()
    }

    /** "Manter edições": o texto editado vira um novo livro da biblioteca (`<nome>_editado`), pronto para ler ou gerar audiobook. */
    private fun guardarEdicoesComoLivro(trechoPath: String, trechoNome: String?) {
        val nome = trechoNome ?: File(trechoPath).name
        activity.lifecycleScope.launch {
            val livro = runCatching {
                com.jonjonesbr.audiobookgen.data.BibliotecaStore.importarArquivo(
                    activity.applicationContext, File(trechoPath), nome, com.jonjonesbr.audiobookgen.domain.OrigemLivro.ARQUIVO, null
                )
            }.getOrNull()
            Toast.makeText(
                activity,
                if (livro != null) activity.getString(R.string.toast_edicoes_salvas, livro.titulo) else activity.getString(R.string.toast_save_selection_error),
                Toast.LENGTH_LONG
            ).show()
            if (livro != null) activity.finish() else salvandoEdicoes = false
        }
    }

    fun aplicarEdicoesPendentes() {
        callbacks.consumirEdicoesAdapter().forEach { (indice, texto) ->
            viewModel.atualizarParagrafoEditado(indice, texto)
        }
    }

    private companion object {
        /** A seta de "Mais opções" é o chevron "próximo" girado: para baixo fechado, para cima aberto. */
        const val SETA_FECHADA = 90f
        const val SETA_ABERTA = -90f
    }
}
