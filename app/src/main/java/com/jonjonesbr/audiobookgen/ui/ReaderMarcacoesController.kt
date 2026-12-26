package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.ChipGroup
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.BookmarkStore
import com.jonjonesbr.audiobookgen.data.HighlightStore
import com.jonjonesbr.audiobookgen.domain.MarcacaoExportavel
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import com.jonjonesbr.audiobookgen.domain.TextoExportacaoMarcacoes
import com.jonjonesbr.audiobookgen.domain.recortarTrecho
import com.jonjonesbr.audiobookgen.domain.semAcentos
import com.jonjonesbr.audiobookgen.domain.termosDaBusca
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.util.abrirExpandida
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.util.progressoLivroPct
import java.io.File

// Constante movida do companion de ReaderActivity (T2.2) — usada só no bloco de marcadores.
private const val BOOKMARK_NOME_MAX = 40

/** Percentual de 0 a 100 mostrado ao lado do trecho marcado. */
private const val PERCENTUAL_MAXIMO = 100

/**
 * Marcadores (bookmarks) e destaques do leitor — extraído de [ReaderActivity] pra reduzir o
 * tamanho do arquivo (T2.2). Padrão do projeto: activity + viewModel + callbacks no
 * construtor, sem acessar campos da Activity.
 */
class ReaderMarcacoesController(
    private val activity: AppCompatActivity,
    private val viewModel: ReaderViewModel,
    private val callbacks: Callbacks,
) {
    private val dialogos = DialogosAbertos(activity)
    private fun androidx.appcompat.app.AlertDialog.Builder.exibir(): androidx.appcompat.app.AlertDialog = dialogos.mostrar(this)

    // A folha (BottomSheetDialog) não passa pelo DialogosAbertos: ela é fechada junto com a Activity (rotação, saída),
    // para não deixar a janela vazada (WindowLeaked).
    private var folhaAberta: BottomSheetDialog? = null

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                folhaAberta?.takeIf { it.isShowing }?.dismiss()
                folhaAberta = null
            }
        })
    }

    data class Callbacks(
        val obterCaminhoArquivo: () -> String,
        val obterParagrafoAtual: () -> Int?,
        val rolarParaParagrafo: (Int) -> Unit,
        val atualizarIconeBookmarkView: (temBookmark: Boolean, descricao: String) -> Unit,
        val atualizarDestaquesAdapter: (Map<Int, List<IntRange>>) -> Unit,
    )

    // ── Bookmarks (T4.2, revisado — bugfix e simplificação pra ficar intuitivo) ─────

    /**
     * Marca/desmarca a posição atual com um toque só: sem diálogo, sem risco de duplicar
     * (verifica se o parágrafo atual já tem marcador antes de decidir adicionar ou remover).
     * O nome é sugerido automaticamente do início do parágrafo — o mesmo texto que já
     * aparece na lista de marcadores, então digitar um nome não agregava o suficiente pra
     * justificar um diálogo extra no caminho mais comum ("marcar aqui rapidinho").
     */
    fun alternarBookmarkNaPosicaoAtual() {
        alternarBookmark(callbacks.obterParagrafoAtual() ?: return)
    }

    private fun alternarBookmark(indice: Int) {
        val texto = viewModel.textoEfetivo() ?: return
        val existente = BookmarkStore.listarPara(activity, callbacks.obterCaminhoArquivo())
            .find { it.indiceParagrafo == indice }
        if (existente != null) {
            BookmarkStore.remover(activity, existente.id)
            Toast.makeText(activity, R.string.toast_bookmark_removido, Toast.LENGTH_SHORT).show()
        } else {
            val nome = texto.paragrafos.getOrNull(indice)?.texto?.take(BOOKMARK_NOME_MAX)?.trim()
                ?.ifBlank { null } ?: activity.getString(R.string.bookmark_nome_padrao, indice + 1)
            BookmarkStore.adicionar(activity, callbacks.obterCaminhoArquivo(), nome, indice)
            Toast.makeText(activity, R.string.toast_bookmark_adicionado, Toast.LENGTH_SHORT).show()
        }
        // O ícone da barra é sempre o do parágrafo visível, que pode não ser o marcado agora.
        atualizarIconeBookmark(callbacks.obterParagrafoAtual())
    }

    /** Operações por índice, para a folha do parágrafo tocado no "Ler sem áudio". */
    fun acoesPorIndice() = AcoesDeMarcacao(
        temMarcador = { indice ->
            BookmarkStore.listarPara(activity, callbacks.obterCaminhoArquivo()).any { it.indiceParagrafo == indice }
        },
        alternarMarcador = { indice -> alternarBookmark(indice) },
        destacar = { indice, inicio, fim -> mostrarDialogDestacarTrecho(indice, inicio, fim) },
    )

    /**
     * Ícone e descrição do botão de marcador refletem se a posição ATUAL já está marcada —
     * sem isso, o usuário não tinha como saber se um toque ia adicionar ou remover.
     */
    fun atualizarIconeBookmark(indice: Int?) {
        val temBookmark = indice != null &&
            BookmarkStore.listarPara(activity, callbacks.obterCaminhoArquivo()).any { it.indiceParagrafo == indice }
        callbacks.atualizarIconeBookmarkView(
            temBookmark,
            activity.getString(
                if (temBookmark) R.string.cd_bookmark_remover else R.string.cd_bookmark_adicionar
            )
        )
    }

    // ── Destaques (T3.5) ─────────────────────────────────────────────────────

    /** Recarrega os destaques salvos do livro atual para o adapter e força repintura. */
    fun carregarDestaques() {
        callbacks.atualizarDestaquesAdapter(
            HighlightStore.listarPara(activity, callbacks.obterCaminhoArquivo())
                .groupBy({ it.indiceParagrafo }, { it.inicio until it.fim })
        )
    }

    fun mostrarDialogDestacarTrecho(indiceParagrafo: Int, inicio: Int, fim: Int) {
        dialogoNota(R.string.destaque_dialog_titulo, "") { nota ->
            val paragrafo = viewModel.textoEfetivo()?.paragrafos?.getOrNull(indiceParagrafo)?.texto ?: ""
            HighlightStore.adicionar(
                activity,
                callbacks.obterCaminhoArquivo(),
                HighlightStore.NovoDestaque(
                    indiceParagrafo = indiceParagrafo,
                    trecho = inicio until fim,
                    nota = nota,
                    textoDoTrecho = recortarTrecho(paragrafo, inicio, fim),
                ),
            )
            carregarDestaques()
            Toast.makeText(activity, R.string.toast_destaque_adicionado, Toast.LENGTH_SHORT).show()
        }
    }

    private fun dialogoNota(titulo: Int, nota: String, salvar: (String) -> Unit) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_nota_destaque, null)
        val input = view.findViewById<EditText>(R.id.campoNotaDestaque).apply {
            setText(nota)
            setSelection(text.length)
        }
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(titulo)
            .setView(view)
            .setPositiveButton(R.string.bookmark_dialog_salvar) { _, _ -> salvar(input.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    private class LinhaMarcacao(
        val indiceParagrafo: Int,
        val idDestaque: String?,
        val conteudo: MarcacaoExportavel,
        val percentual: String,
        val remover: () -> Unit,
    ) {
        val chave by lazy { semAcentos("${conteudo.trecho} ${conteudo.nota} ${conteudo.capitulo}") }
    }

    fun mostrarDialogListarMarcacoes() {
        val folha = BottomSheetDialog(activity)
        val raiz = activity.layoutInflater.inflate(R.layout.bottom_sheet_marcacoes, null)
        folha.setContentView(raiz)
        folha.abrirExpandida()
        folha.manterAcimaDaBarraDeNavegacao(raiz)
        val busca = raiz.findViewById<EditText>(R.id.buscaMarcacoes)
        val filtro = raiz.findViewById<ChipGroup>(R.id.filtroMarcacoes)
        val marcadores = raiz.findViewById<LinearLayout>(R.id.listaMarcadores)
        val destaques = raiz.findViewById<LinearLayout>(R.id.listaDestaques)
        val linhas = mutableListOf<Pair<LinhaMarcacao, View>>()

        // Ao digitar, só muda a visibilidade. As linhas são recriadas apenas após editar ou apagar.
        fun filtrar() {
            val termos = termosDaBusca(busca.text.toString())
            val tipo = filtro.checkedChipId
            val resultados = linhas.mapNotNull { (linha, view) ->
                val incluir = when (tipo) {
                    R.id.filtroMarcadores -> linha.idDestaque == null
                    R.id.filtroDestaques -> linha.idDestaque != null
                    R.id.filtroComNotas -> linha.conteudo.nota.isNotBlank()
                    else -> true
                }
                view.isVisible = incluir && termos.all { it in linha.chave }
                linha.takeIf { view.isVisible }
            }
            mostrarResultados(raiz, resultados, linhas.isEmpty())
        }

        fun recarregar() {
            marcadores.removeAllViews()
            destaques.removeAllViews()
            linhas.clear()
            carregarLinhas().forEach { linha ->
                val lista = if (linha.idDestaque == null) marcadores else destaques
                val view = criarLinhaMarcacao(folha, lista, linha) { recarregar() }
                lista.addView(view)
                linhas.add(linha to view)
            }
            busca.isVisible = linhas.isNotEmpty()
            filtro.isVisible = linhas.isNotEmpty()
            filtrar()
        }
        recarregar()
        busca.doAfterTextChanged { filtrar() }
        filtro.setOnCheckedStateChangeListener { _, _ -> filtrar() }
        folhaAberta = folha
        folha.show()
    }

    private fun mostrarResultados(raiz: View, resultados: List<LinhaMarcacao>, livroVazio: Boolean) {
        raiz.findViewById<View>(R.id.secaoMarcadores).isVisible = resultados.any { it.idDestaque == null }
        raiz.findViewById<View>(R.id.secaoDestaques).isVisible = resultados.any { it.idDestaque != null }
        raiz.findViewById<TextView>(R.id.vazioMarcacoes).apply {
            isVisible = resultados.isEmpty()
            setText(if (livroVazio) R.string.marcacoes_vazio else R.string.busca_sem_resultados)
        }
        raiz.findViewById<TextView>(R.id.acaoExportarMarcacoes).apply {
            isVisible = resultados.isNotEmpty()
            text = activity.getString(R.string.marcacoes_exportar_qtd, resultados.size)
            setOnClickListener { exportarMarcacoes(resultados) }
        }
    }

    private fun carregarLinhas(): List<LinhaMarcacao> {
        val caminho = callbacks.obterCaminhoArquivo()
        val texto = viewModel.textoEfetivo()
        val marcadores = BookmarkStore.listarPara(activity, caminho).sortedBy { it.indiceParagrafo }.map { bm ->
            LinhaMarcacao(
                indiceParagrafo = bm.indiceParagrafo,
                idDestaque = null,
                conteudo = MarcacaoExportavel(capituloDoParagrafo(texto, bm.indiceParagrafo), bm.nome, ""),
                percentual = percentualDoParagrafo(texto, bm.indiceParagrafo),
                remover = {
                    BookmarkStore.remover(activity, bm.id)
                    Toast.makeText(activity, R.string.toast_bookmark_removido, Toast.LENGTH_SHORT).show()
                    atualizarIconeBookmark(callbacks.obterParagrafoAtual())
                },
            )
        }
        val destaques = HighlightStore.listarPara(activity, caminho).sortedBy { it.indiceParagrafo }.map { d ->
            LinhaMarcacao(
                indiceParagrafo = d.indiceParagrafo,
                idDestaque = d.id,
                conteudo = MarcacaoExportavel(
                    capitulo = capituloDoParagrafo(texto, d.indiceParagrafo),
                    trecho = trechoDoDestaque(texto, d.indiceParagrafo, d.inicio, d.fim),
                    nota = d.nota,
                ),
                percentual = percentualDoParagrafo(texto, d.indiceParagrafo),
                remover = {
                    HighlightStore.remover(activity, d.id)
                    carregarDestaques()
                    Toast.makeText(activity, R.string.toast_destaque_removido, Toast.LENGTH_SHORT).show()
                },
            )
        }
        return marcadores + destaques
    }

    private fun criarLinhaMarcacao(
        folha: BottomSheetDialog,
        pai: LinearLayout,
        linha: LinhaMarcacao,
        aoAlterar: () -> Unit,
    ): View {
        val view = activity.layoutInflater.inflate(R.layout.item_marcacao, pai, false)
        view.findViewById<ImageView>(R.id.iconeMarcacao).setImageResource(
            if (linha.idDestaque != null) R.drawable.ic_marca_texto else R.drawable.ic_bookmark_filled
        )
        view.findViewById<TextView>(R.id.trechoMarcacao).text = linha.conteudo.trecho
        view.findViewById<TextView>(R.id.notaMarcacao).apply {
            text = linha.conteudo.nota
            visibility = if (linha.conteudo.nota.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.capituloMarcacao).apply {
            text = linha.conteudo.capitulo
            visibility = if (linha.conteudo.capitulo.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.percentualMarcacao).apply {
            text = linha.percentual
            visibility = if (linha.percentual.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<View>(R.id.linhaPosicaoMarcacao).visibility =
            if (linha.conteudo.capitulo.isBlank() && linha.percentual.isBlank()) View.GONE else View.VISIBLE
        linha.idDestaque?.let { id ->
            val titulo = if (linha.conteudo.nota.isBlank()) R.string.marcacoes_adicionar_nota
                else R.string.marcacoes_editar_nota
            val editar = view.findViewById<View>(R.id.editarNotaMarcacao)
            editar.isVisible = true
            editar.contentDescription = activity.getString(titulo)
            editar.setOnClickListener {
                dialogoNota(titulo, linha.conteudo.nota) { nota ->
                    HighlightStore.editarNota(activity, id, nota)
                    aoAlterar()
                }
            }
        }
        // Salto exato ao topo, como antes: fecha a folha e rola para o parágrafo.
        view.setOnClickListener {
            folha.dismiss()
            callbacks.rolarParaParagrafo(linha.indiceParagrafo)
        }
        view.findViewById<View>(R.id.removerMarcacao).setOnClickListener {
            confirmarRemocaoMarcacao {
                linha.remover()
                aoAlterar()
            }
        }
        return view
    }

    /** Confirmação curta antes de apagar: marcação apagada não volta, e a lixeira fica perto do toque da linha. */
    private fun confirmarRemocaoMarcacao(aoConfirmar: () -> Unit) {
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setMessage(R.string.marcacoes_remover_confirma)
            .setPositiveButton(R.string.btn_remover_marcador) { _, _ -> aoConfirmar() }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    /** Exporta só os resultados da busca e do filtro, intercalados na ordem do livro. */
    private fun exportarMarcacoes(itens: List<LinhaMarcacao>) {
        val caminho = callbacks.obterCaminhoArquivo()
        val titulo = BibliotecaStore.tituloPorCaminho(activity, caminho)
            ?: File(caminho).nameWithoutExtension
        val conteudo = TextoExportacaoMarcacoes.montar(
            titulo,
            itens.sortedBy { it.indiceParagrafo }.map { it.conteudo },
            activity.getString(R.string.marcacoes_exportar_rotulo_nota),
        )
        val envio = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, titulo)
            putExtra(Intent.EXTRA_TEXT, conteudo)
        }
        activity.startActivity(
            Intent.createChooser(envio, activity.getString(R.string.marcacoes_exportar_chooser))
        )
    }

    /** Quanto do livro foi lido até o parágrafo ("42%"); vazio se o texto ainda não estiver carregado. */
    private fun percentualDoParagrafo(texto: TextoExtraido?, indice: Int): String {
        if (texto == null) return ""
        val porcento = (progressoLivroPct(texto.paragrafos, indice, texto.totalChars) * PERCENTUAL_MAXIMO).toInt()
        return activity.getString(R.string.marcacoes_percentual, porcento)
    }

    /** Capítulo (título legível) do parágrafo; vazio se o texto ou o capítulo não for conhecido. */
    private fun capituloDoParagrafo(texto: TextoExtraido?, indice: Int): String {
        if (texto == null) return ""
        val paragrafo = texto.paragrafos.getOrNull(indice) ?: return ""
        return texto.capitulos.getOrNull(paragrafo.indiceCapitulo)
            ?.let { NavegacaoCapitulos.tituloLimpo(it.titulo) }
            .orEmpty()
    }

    /** Trecho marcado como destaque; "…" se o parágrafo não estiver mais disponível. */
    private fun trechoDoDestaque(texto: TextoExtraido?, indice: Int, inicio: Int, fim: Int): String {
        if (texto == null) return "…"
        val paragrafo = texto.paragrafos.getOrNull(indice)?.texto ?: return "…"
        val ini = inicio.coerceIn(0, paragrafo.length)
        val fimLimpo = fim.coerceIn(ini, paragrafo.length)
        return paragrafo.substring(ini, fimLimpo).trim().ifBlank { "…" }
    }
}
