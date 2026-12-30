package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Lista de capítulos do bottom sheet "Capítulos": marca os já lidos (antes do [atual]) e o atual, mostra
 * discretas as partes técnicas (capa, direitos, sumário), filtra pela busca e, com [selecionados], deixa
 * marcar capítulos para converter em audiobook (o que os chips do leitor faziam).
 */
class CapituloTocAdapter(
    private val capitulos: List<Capitulo>,
    private val atual: Int,
    private val selecionados: MutableSet<Int>?,
    private val onCapituloTocado: (Int) -> Unit,
    private val onSelecaoMudou: () -> Unit = {}
) : RecyclerView.Adapter<CapituloTocAdapter.VH>() {

    private var visiveis: List<Int> = capitulos.indices.toList()

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvLido: TextView = itemView.findViewById(R.id.tvCapituloTocLido)
        val tvTitulo: TextView = itemView.findViewById(R.id.tvCapituloTocTitulo)
        val tvAtivo: TextView = itemView.findViewById(R.id.tvCapituloTocAtivo)
        val chkConverter: CheckBox = itemView.findViewById(R.id.chkCapituloTocConverter)
    }

    /** Mostra só os capítulos cujo título contém [busca]. */
    fun filtrar(busca: String) {
        visiveis = NavegacaoCapitulos.filtrar(capitulos, busca)
        notifyDataSetChanged()
    }

    fun marcadosVisiveis(): Int {
        val alvo = selecionados ?: return 0
        return if (visiveis.size == capitulos.size) alvo.size else visiveis.count { it in alvo }
    }

    /** O intervalo usa a numeração original mesmo quando a busca esconde parte dele. */
    fun marcarIntervalo(intervalo: IntRange) {
        val alvo = selecionados ?: return
        var mudou = false
        for (i in visiveis.indices) {
            val indice = visiveis[i]
            if (indice in intervalo && alvo.add(indice)) {
                notifyItemChanged(i)
                mudou = true
            }
        }
        // Também marca capítulos do intervalo que a busca ocultou no momento.
        if (alvo.addAll(intervalo)) mudou = true
        if (mudou) onSelecaoMudou()
    }

    /** "Marcar todos" / "Desmarcar todos": vale para os capítulos mostrados (respeitando a busca). */
    fun marcarTodosVisiveis(marcar: Boolean) {
        val alvo = selecionados ?: return
        for (i in visiveis.indices) {
            val indice = visiveis[i]
            val alterou = if (marcar) alvo.add(indice) else alvo.remove(indice)
            if (alterou) notifyItemChanged(i)
        }
        onSelecaoMudou()
    }

    /** Posição do capítulo atual na lista mostrada (-1 se a busca o escondeu). */
    fun posicaoDoAtual(): Int = visiveis.indexOf(atual)

    /** Índice, na lista completa de capítulos, do que está na [posicao] da lista mostrada (0 se não há item). */
    fun capituloNaPosicao(posicao: Int): Int = visiveis.getOrNull(posicao) ?: 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_capitulo_toc, parent, false)
        return VH(view)
    }

    override fun getItemCount() = visiveis.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val indice = visiveis[position]
        val titulo = capitulos[indice].titulo
        val ctx = holder.itemView.context
        val limpo = NavegacaoCapitulos.tituloLimpo(titulo)
        holder.tvTitulo.text = if (selecionados == null) limpo
            else ctx.getString(R.string.capitulo_barra, indice + 1, capitulos.size, limpo)
        holder.tvTitulo.alpha = if (NavegacaoCapitulos.ehParteTecnica(titulo)) ALFA_PARTE_TECNICA else 1f
        val estilo = if (indice == atual) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        holder.tvTitulo.setTypeface(null, estilo)
        holder.tvLido.visibility = if (indice < atual) View.VISIBLE else View.INVISIBLE
        holder.tvAtivo.visibility = if (indice == atual) View.VISIBLE else View.INVISIBLE
        holder.tvAtivo.text = "●"
        holder.itemView.contentDescription = when {
            indice == atual -> ctx.getString(R.string.cd_capitulo_toc_atual, holder.tvTitulo.text)
            indice < atual -> ctx.getString(R.string.cd_capitulo_toc_lido, holder.tvTitulo.text)
            else -> holder.tvTitulo.text
        }
        holder.itemView.setOnClickListener { onCapituloTocado(indice) }

        holder.chkConverter.setOnCheckedChangeListener(null)
        holder.chkConverter.visibility = if (selecionados != null) View.VISIBLE else View.GONE
        holder.chkConverter.isChecked = selecionados?.contains(indice) == true
        holder.chkConverter.contentDescription =
            ctx.getString(R.string.cd_marcar_capitulo_converter, holder.tvTitulo.text)
        holder.chkConverter.setOnCheckedChangeListener { _, marcado ->
            if (marcado) selecionados?.add(indice) else selecionados?.remove(indice)
            onSelecaoMudou()
        }
    }

    private companion object {
        const val ALFA_PARTE_TECNICA = 0.55f
    }
}
