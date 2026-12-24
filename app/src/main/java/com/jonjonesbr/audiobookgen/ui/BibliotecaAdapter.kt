package com.jonjonesbr.audiobookgen.ui

import android.graphics.drawable.BitmapDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.util.marcarComoBotao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/** O que a grade da biblioteca mostra: o cartão "Continuar" (largura total) e os livros. */
sealed interface ItemBiblioteca {
    val chave: String

    /** [tocando]: a leitura guiada deste livro está tocando agora (o botão vira "pausar"). */
    data class Continuar(
        val livro: LivroBiblioteca,
        val progresso: Float,
        val tocando: Boolean = false,
        val detalhes: String = "",
        val verificandoAudio: Boolean = false,
    ) : ItemBiblioteca {
        override val chave get() = "continuar"
    }

    data class Livro(val livro: LivroBiblioteca, val progresso: Float?, val temAudio: Boolean) : ItemBiblioteca {
        override val chave get() = "livro:${livro.id}"
    }
}

class BibliotecaAdapter(
    private val scope: CoroutineScope,
    private val capaDe: (LivroBiblioteca) -> File?,
    private val onLer: (LivroBiblioteca) -> Unit,
    private val onAbrir: (LivroBiblioteca, continuar: Boolean) -> Unit,
    private val onMenu: (View, LivroBiblioteca) -> Unit,
    /** Botão de tocar do cartão "Continuar": retoma a leitura guiada (ou pausa/retoma a que já está aberta). */
    private val onTocar: (LivroBiblioteca) -> Unit
) : ListAdapter<ItemBiblioteca, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int) = if (getItem(position) is ItemBiblioteca.Continuar) TIPO_CONTINUAR else TIPO_LIVRO

    /** Quantas colunas o item ocupa: o cartão Continuar usa a linha toda. */
    fun colunasDoItem(position: Int, total: Int) = if (getItemViewType(position) == TIPO_CONTINUAR) total else 1

    class VHContinuar(view: View) : RecyclerView.ViewHolder(view) {
        val ler: View = view.findViewById(R.id.btnContinuarLer)
        val voz: TextView = view.findViewById(R.id.tvContinuarVoz)
        val cartao: LinearLayout = view.findViewById(R.id.cartaoContinuar)
        val capa: CapaView = view.findViewById(R.id.ivContinuarCapa)
        val titulo: TextView = view.findViewById(R.id.tvContinuarTitulo)
        val autor: TextView = view.findViewById(R.id.tvContinuarAutor)
        val barra: ProgressBar = view.findViewById(R.id.pbContinuar)
        val pct: TextView = view.findViewById(R.id.tvContinuarPct)
        val tocar: ImageView = view.findViewById(R.id.btnContinuarTocar)
    }

    class VHLivro(view: View) : RecyclerView.ViewHolder(view) {
        init { view.marcarComoBotao() } // uma vez por view; o delegate fica com ela ao ser reciclada
        val capa: CapaView = view.findViewById(R.id.ivBibCapa)
        val titulo: TextView = view.findViewById(R.id.tvBibTitulo)
        val audio: ImageView = view.findViewById(R.id.ivBibAudio)
        val estado: TextView = view.findViewById(R.id.tvBibEstado)
        val mais: ImageButton = view.findViewById(R.id.btnBibMais)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TIPO_CONTINUAR) {
            VHContinuar(inflater.inflate(R.layout.item_biblioteca_continuar, parent, false))
        } else {
            VHLivro(inflater.inflate(R.layout.item_biblioteca_livro, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ItemBiblioteca.Continuar -> {
                val h = holder as VHContinuar
                val livro = item.livro
                h.titulo.text = livro.titulo
                h.ler.setOnClickListener { onLer(livro) }
                h.voz.text = item.detalhes
                h.voz.visibility = if (item.detalhes.isEmpty()) View.GONE else View.VISIBLE
                h.autor.text = livro.autor.orEmpty()
                h.autor.visibility = if (livro.autor.isNullOrBlank()) View.GONE else View.VISIBLE
                h.barra.progress = (item.progresso * BARRA_MAX).toInt()
                h.pct.text = textoDoProgresso(h.itemView.context, item.progresso)
                mostrarCapa(h.capa, livro)
                h.cartao.marcarComoBotao()
                // Cartão → tela do livro (voz, capítulos, ler sem áudio, gerar audiobook); botão → ouvir.
                h.cartao.setOnClickListener { onAbrir(livro, false) }
                h.cartao.setOnLongClickListener { onMenu(h.cartao, livro); true }
                h.tocar.setImageResource(if (item.tocando) R.drawable.ic_player_pause else R.drawable.ic_player_play)
                h.tocar.contentDescription = h.itemView.context.getString(
                    if (item.tocando) R.string.bib_continuar_pausar else R.string.bib_continuar_ouvir
                )
                h.tocar.isEnabled = !item.verificandoAudio
                h.tocar.alpha = if (item.verificandoAudio) ALFA_DESABILITADO else ALFA_HABILITADO
                h.tocar.setOnClickListener { onTocar(livro) }
            }
            is ItemBiblioteca.Livro -> {
                val h = holder as VHLivro
                val livro = item.livro
                val ctx = h.itemView.context
                h.titulo.text = livro.titulo
                // Com áudio, o ícone de fone aparece antes do texto; o texto segue o progresso como nos outros livros.
                h.audio.visibility = if (item.temAudio) View.VISIBLE else View.GONE
                h.estado.text = when {
                    item.progresso != null && item.progresso > 0f -> textoDoProgresso(ctx, item.progresso)
                    else -> ctx.getString(R.string.bib_nao_iniciado)
                }
                mostrarCapa(h.capa, livro)
                h.itemView.setOnClickListener { onAbrir(livro, false) }
                h.itemView.setOnLongClickListener { onMenu(h.itemView, livro); true }
                // Botão visível: o mesmo menu do long-press (o long-press no botão também abre,
                // senão o toque longo não chegaria ao cartão)
                h.mais.setOnClickListener { onMenu(h.mais, livro) }
                h.mais.setOnLongClickListener { onMenu(h.mais, livro); true }
            }
        }
    }

    private var literata: android.graphics.Typeface? = null
    private var literataCarregada = false

    /** Literata (fonte embutida), carregada uma vez; null cai na serifa do sistema. */
    private fun serifa(view: View): android.graphics.Typeface? {
        if (!literataCarregada) {
            literataCarregada = true
            literata = runCatching { androidx.core.content.res.ResourcesCompat.getFont(view.context, R.font.literata) }.getOrNull()
        }
        return literata
    }

    /** Capa tipográfica na hora; se o livro tem imagem própria, troca quando ela carregar (a marca evita capa errada na rolagem). */
    private fun mostrarCapa(view: CapaView, livro: LivroBiblioteca) {
        view.tag = livro.id
        val arquivo = capaDe(livro)
        val pronta = arquivo?.let(CapasDaBiblioteca::emCache)
        if (pronta != null) {
            view.setImageDrawable(BitmapDrawable(view.resources, pronta))
            return
        }
        view.setImageDrawable(CapaTipografica(livro.titulo, livro.autor, livro.id, serifa(view)))
        if (arquivo == null) return
        scope.launch {
            val imagem = CapasDaBiblioteca.carregar(arquivo) ?: return@launch
            if (view.tag == livro.id) view.setImageDrawable(BitmapDrawable(view.resources, imagem))
        }
    }

    private companion object {
        const val TIPO_CONTINUAR = 0
        const val TIPO_LIVRO = 1
        const val BARRA_MAX = 1000
        const val PCT = 100
        const val ALFA_DESABILITADO = 0.5f
        const val ALFA_HABILITADO = 1f
        val DIFF = object : DiffUtil.ItemCallback<ItemBiblioteca>() {
            override fun areItemsTheSame(a: ItemBiblioteca, b: ItemBiblioteca) = a.chave == b.chave
            override fun areContentsTheSame(a: ItemBiblioteca, b: ItemBiblioteca) = a == b
        }
    }

    /** "42% lido"; abaixo de 1% diz "Começou a ler" (antes aparecia "0% lido" num livro já começado). */
    private fun textoDoProgresso(ctx: android.content.Context, progresso: Float): String {
        val pct = (progresso * PCT).toInt()
        return if (pct < 1) {
            ctx.getString(R.string.bib_progresso_comecou)
        } else {
            ctx.getString(R.string.bib_progresso, pct)
        }
    }
}
