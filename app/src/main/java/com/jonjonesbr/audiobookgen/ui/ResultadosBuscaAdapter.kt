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
        val indice = getItem(position)
        val paragrafo = livro.paragrafos[indice]
        val capitulo = livro.capitulos.getOrNull(paragrafo.indiceCapitulo)
        val titulo = capitulo?.let { NavegacaoCapitulos.tituloLimpo(it.titulo) }.orEmpty()
        val numero = parent.context.getString(R.string.notif_paragrafo, indice + 1)
        linha.findViewById<TextView>(R.id.tvResultadoCapitulo).text =
            if (titulo.isBlank()) numero else "$titulo · $numero"
        linha.findViewById<View>(R.id.tvResultadoAtual).visibility =
            if (position == atual) View.VISIBLE else View.GONE
        val previa = previaBusca(paragrafo.texto, trechos[indice].orEmpty())
        linha.findViewById<TextView>(R.id.tvResultadoPrevia).text = SpannableString(previa.texto).apply {
            aplicarDestaques(previa.destaques, length, COR_TRECHO_BUSCA)
        }
        return linha
    }
}
