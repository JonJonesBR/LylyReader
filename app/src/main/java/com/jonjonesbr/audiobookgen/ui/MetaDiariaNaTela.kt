package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.StatsStore.DiaStats
import com.jonjonesbr.audiobookgen.domain.MetaDiaria
import com.jonjonesbr.audiobookgen.domain.minutosTotais

private const val SUGESTAO_MINUTOS = 20

/** Mesma janela do gráfico, com hoje na última posição mesmo quando ainda não há minutos. */
internal fun StatisticsActivity.preencherMetaDiaria(meta: MetaDiaria?, dias: List<DiaStats>, registroLigado: Boolean) {
    findViewById<View>(R.id.tvMetaPausada).isVisible = !registroLigado
    findViewById<TextView>(R.id.btnMetaDiaria).setText(
        if (meta == null) R.string.stats_meta_definir else R.string.stats_meta_editar
    )
    val semana = findViewById<TextView>(R.id.tvMetaSemana)
    semana.isVisible = meta != null
    findViewById<View>(R.id.blocoMetaHoje).isVisible = meta != null
    if (meta == null) return

    val hoje = dias.last()
    val faltam = meta.restantes(hoje)
    findViewById<TextView>(R.id.tvMetaHoje).text = getString(R.string.stats_meta_hoje, hoje.minutosTotais, meta.minutos)
    findViewById<ProgressBar>(R.id.progressoMeta).apply {
        max = meta.minutos
        progress = meta.minutos - faltam
    }
    findViewById<TextView>(R.id.tvMetaRestante).text = if (faltam == 0) {
        getString(R.string.stats_meta_atingida)
    } else {
        resources.getQuantityString(R.plurals.stats_meta_restante, faltam, faltam)
    }
    semana.text = getString(R.string.stats_meta_semana, dias.count(meta::atingida), dias.size)
}

internal fun StatisticsActivity.editarMetaDiaria(
    dialogos: DialogosAbertos,
    atual: MetaDiaria?,
    salvar: (MetaDiaria?) -> Unit
) {
    val conteudo = layoutInflater.inflate(R.layout.dialog_meta_diaria, null, false)
    val campo = conteudo.findViewById<EditText>(R.id.etMetaMinutos)
    campo.setText((atual?.minutos ?: SUGESTAO_MINUTOS).toString())
    val builder = AlertDialog.Builder(this)
        .setTitle(R.string.stats_meta_titulo)
        .setMessage(R.string.stats_meta_explicacao)
        .setView(conteudo)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.stats_meta_salvar, null)
    if (atual != null) builder.setNeutralButton(R.string.stats_meta_desativar) { _, _ -> salvar(null) }

    val dialogo = dialogos.mostrar(builder)
    val confirmar = dialogo.getButton(AlertDialog.BUTTON_POSITIVE)
    confirmar.setOnClickListener {
        val meta = MetaDiaria.deMinutos(campo.text.toString().toIntOrNull() ?: 0)
        if (meta == null) {
            campo.error = getString(R.string.stats_meta_erro, MetaDiaria.MAX_MINUTOS)
        } else {
            salvar(meta)
            dialogo.dismiss()
        }
    }
    campo.setOnEditorActionListener { _, acao, _ ->
        acao == EditorInfo.IME_ACTION_DONE && confirmar.performClick()
    }
}
