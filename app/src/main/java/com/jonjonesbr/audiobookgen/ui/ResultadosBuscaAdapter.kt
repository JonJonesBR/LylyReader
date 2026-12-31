package com.jonjonesbr.audiobookgen.ui

import android.text.SpannableString
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.util.previaBusca

/** Uma linha por parágrafo, como nas setas da busca. Só monta as prévias visíveis. */
internal class ResultadosBuscaAdapter(
    private val livro: TextoExtraido,
    private val resultados: List<Int>,
    private val trechos: Map<Int, List<IntRange>>,
    private val atual: Int
) : BaseAdapter() {
    override fun getCount() = resultados.size
    override fun getItem(position: Int) = resultados[position]
    override fun getItemId(position: Int) = getItem(position).toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val linha = convertView ?: LayoutInflater.from(parent.context)
            .inflate(R.layout.item_resultado_busca, parent, false)
        // As views são buscadas uma vez por linha reciclada e guardadas no tag, não a cada getView.
        val partes = linha.tag as? Partes ?: Partes(linha).also { linha.tag = it }
        val indice = getItem(position)
        val paragrafo = livro.paragrafos[indice]
        val capitulo = livro.capitulos.getOrNull(paragrafo.indiceCapitulo)
        val titulo = capitulo?.let { NavegacaoCapitulos.tituloLimpo(it.titulo) }.orEmpty()
        val numero = parent.context.getString(R.string.notif_paragrafo, indice + 1)
        partes.capitulo.text = if (titulo.isBlank()) numero else "$titulo · $numero"
        partes.atual.visibility = if (position == atual) View.VISIBLE else View.GONE
        val previa = previaBusca(paragrafo.texto, trechos[indice].orEmpty())
        partes.previa.text = SpannableString(previa.texto).apply {
            aplicarDestaques(previa.destaques, length, COR_TRECHO_BUSCA)
        }
        return linha
    }

    /** Views de uma linha de resultado, guardadas no tag da linha para não refazer findViewById a cada rolagem. */
    private class Partes(linha: View) {
        val capitulo: TextView = linha.findViewById(R.id.tvResultadoCapitulo)
        val atual: View = linha.findViewById(R.id.tvResultadoAtual)
        val previa: TextView = linha.findViewById(R.id.tvResultadoPrevia)
    }
}
