package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.GruposVozesPorIdioma
import com.jonjonesbr.audiobookgen.util.VoiceOption

internal class VoiceListAdapter(
    private val context: Context,
    private val estado: EstadoListaVozes,
    private val acoes: AcoesListaVozes,
    private var grupos: GruposVozesPorIdioma,
    inicialmenteExpandido: Boolean,
    inicialmenteMaisMotoresExpandidos: Boolean,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var outrasExpandidas = inicialmenteExpandido
    private var maisMotoresExpandidos = inicialmenteMaisMotoresExpandidos
    private var query = ""
    private var categoria = FiltroCategoria.TODAS
    private var items: List<VoiceRow> = emptyList()

    inner class SectionVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.tvVoiceSectionTitle)
        val chevron: TextView = itemView.findViewById(R.id.tvVoiceSectionChevron)
    }

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.tvVoiceName)
        val meta: TextView = itemView.findViewById(R.id.tvVoiceMeta)
        val favoriteBtn: ImageButton = itemView.findViewById(R.id.btnVoiceFavorite)
        val deleteBtn: ImageButton = itemView.findViewById(R.id.btnVoiceDelete)
        val previewContainer: View = itemView.findViewById(R.id.flVoicePreview)
        val preview: Button = itemView.findViewById(R.id.btnVoicePreview)
        val previewCarregando: ProgressBar = itemView.findViewById(R.id.pbVoicePreview)
    }

    init {
        atualizar()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is VoiceRow.Section -> TYPE_SECTION
        is VoiceRow.Voice -> TYPE_VOICE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_SECTION) {
            SectionVH(inflater.inflate(R.layout.item_voice_section, parent, false))
        } else {
            VH(inflater.inflate(R.layout.item_voz, parent, false))
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = items[position]) {
            is VoiceRow.Section -> bindSection(holder as SectionVH, row)
            is VoiceRow.Voice -> bindVoice(holder as VH, row)
        }
    }

    // Com o payload de amostra, redesenha só o botão da linha: sem piscar a lista nem perder a rolagem (rb-29).
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        val row = items[position]
        if (holder is VH && row is VoiceRow.Voice && payloads.contains(PAYLOAD_AMOSTRA)) {
            bindAmostra(holder, row.option)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    /** Redesenha só as linhas das vozes dadas (rb-29). Id nulo ou fora da lista é ignorado. */
    fun atualizarAmostra(vararg ids: String?) {
        for (id in ids) {
            if (id == null) continue
            val posicao = items.indexOfFirst { it is VoiceRow.Voice && it.option.id == id }
            if (posicao >= 0) notifyItemChanged(posicao, PAYLOAD_AMOSTRA)
        }
    }

    fun atualizar(
        novosGrupos: GruposVozesPorIdioma = grupos,
        novaQuery: String = query,
        novaCategoria: FiltroCategoria = categoria,
    ) {
        grupos = novosGrupos
        query = novaQuery
        categoria = novaCategoria
        val filtro = FiltroAtualLista(grupos, query, categoria, outrasExpandidas, maisMotoresExpandidos)
        val result = VoiceListFormatacao.montarLinhas(context, estado, filtro)
        acoes.aoMudarListaVazia(result.isEmpty())
        val antigos = items
        items = result
        VoiceListFormatacao.calcularDiff(antigos, result).dispatchUpdatesTo(this)
    }

    private fun bindSection(holder: SectionVH, section: VoiceRow.Section) {
        holder.title.text = section.label
        holder.chevron.visibility = if (section.expandable) View.VISIBLE else View.GONE
        holder.chevron.text = if (section.expanded) "⌄" else "›"
        holder.itemView.isClickable = section.expandable
        holder.itemView.isFocusable = section.expandable
        holder.itemView.contentDescription = if (section.expandable) {
            val action = if (section.expanded) R.string.voice_collapse_section else R.string.voice_expand_section
            "${section.label}. ${context.getString(action)}"
        } else {
            null
        }
        holder.itemView.setOnClickListener {
            if (section.expandable) {
                if (section.expandKey == VoiceListFormatacao.SECTION_KEY_MORE_ENGINES) {
                    maisMotoresExpandidos = !maisMotoresExpandidos
                } else {
                    outrasExpandidas = !outrasExpandidas
                }
                acoes.aoAlterarExpansao(outrasExpandidas, maisMotoresExpandidos)
                atualizar()
            }
        }
    }

    private fun bindVoice(holder: VH, row: VoiceRow.Voice) {
        val voice = row.option
        val isSelected = voice.id == estado.selectedVoiceId()
        val nome = VoiceListFormatacao.nomeSemMotor(context, voice)
        holder.name.text = if (isSelected) "✓ $nome" else nome
        holder.name.setTextColor(
            ContextCompat.getColor(context, if (isSelected) R.color.color_primary else R.color.color_on_surface)
        )
        holder.favoriteBtn.setImageResource(
            if (row.favorita) R.drawable.ic_estrela_cheia else R.drawable.ic_estrela_vazia
        )
        holder.favoriteBtn.imageTintList = ContextCompat.getColorStateList(
            context,
            if (row.favorita) R.color.color_primary else R.color.color_on_surface_dim
        )
        holder.favoriteBtn.contentDescription = context.getString(
            if (row.favorita) R.string.voice_desfavoritar_desc else R.string.voice_favoritar_desc,
            nome
        )
        holder.favoriteBtn.setOnClickListener { acoes.aoAlternarFavorita(voice.id, nome) }

        if (voice.isGenerico) {
            holder.meta.visibility = View.GONE
        } else {
            holder.meta.visibility = View.VISIBLE
            holder.meta.text = VoiceListFormatacao.linhaDeDetalhe(context, estado, row)
        }

        val excluivel = VoiceListFormatacao.ehExcluivel(voice)
        holder.deleteBtn.visibility = if (excluivel) View.VISIBLE else View.GONE
        holder.deleteBtn.setOnClickListener { if (excluivel) acoes.aoExcluirClonada(voice) }

        holder.itemView.setOnClickListener { acoes.aoSelecionarVoz(voice) }
        holder.previewContainer.visibility = if (estado.podeFazerPrevia()) View.VISIBLE else View.GONE
        bindAmostra(holder, voice)
        holder.preview.setOnClickListener { acoes.aoClicarPrevia(voice) }
    }

    /**
     * Desenha a fase da amostra na linha (rb-29): ▶ parada; círculo girando (o toque cancela a geração);
     * ■ tocando (o toque para). Na geração o botão fica invisível, para o toque cair no container.
     */
    private fun bindAmostra(holder: VH, voice: VoiceOption) {
        val fase = estado.faseDaAmostra(voice.id)
        if (fase == FaseDaAmostra.PARADA) {
            holder.preview.visibility = View.VISIBLE
            holder.preview.isEnabled = true
            holder.preview.text = PREVIEW_ICON_IDLE
            holder.preview.contentDescription = context.getString(R.string.preview_voz_btn_desc)
            holder.previewCarregando.visibility = View.GONE
            holder.previewContainer.setOnClickListener(null)
            holder.previewContainer.isClickable = false
            holder.previewContainer.contentDescription = null
            return
        }
        if (fase == FaseDaAmostra.GERANDO) {
            holder.preview.visibility = View.INVISIBLE
            holder.previewCarregando.visibility = View.VISIBLE
            holder.previewContainer.setOnClickListener { acoes.aoPararPrevia() }
            holder.previewContainer.isClickable = true
            holder.previewContainer.contentDescription = context.getString(R.string.preview_voz_parar_desc)
        } else {
            holder.preview.visibility = View.VISIBLE
            holder.preview.isEnabled = true
            holder.preview.text = PREVIEW_ICON_STOP
            holder.preview.contentDescription = context.getString(R.string.preview_voz_parar_desc)
            holder.previewCarregando.visibility = View.GONE
            holder.previewContainer.setOnClickListener(null)
            holder.previewContainer.isClickable = false
            holder.previewContainer.contentDescription = null
        }
    }

    private companion object {
        const val PREVIEW_ICON_IDLE = "▶"
        const val PREVIEW_ICON_STOP = "■"
        const val PAYLOAD_AMOSTRA = "amostra"
        const val TYPE_SECTION = 0
        const val TYPE_VOICE = 1
    }
}
