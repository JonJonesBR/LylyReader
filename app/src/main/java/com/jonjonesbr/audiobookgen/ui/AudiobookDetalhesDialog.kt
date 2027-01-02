package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.formatarDuracao
import java.util.Date

private const val MS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L

/** ⋮ > Detalhes: o que o cartão não mostra (autor, tamanho, pasta e nome do arquivo). */
internal fun mostrarDetalhesAudiobook(context: Context, dialogos: DialogosAbertos, item: AudiobookItem) {
    val linhas = buildList {
        item.autor?.let { add("${context.getString(R.string.bib_det_autor)}: $it") }
        val duracao = if (item.duracaoMs > 0) formatarDuracao(item.duracaoMs) else "\u2014"
        add("${context.getString(R.string.lib_det_duracao)}: $duracao")
        add(
            "${context.getString(R.string.bib_det_adicionado)}: " +
                DateFormat.getMediumDateFormat(context).format(Date(item.dataAdicionado))
        )
        add(
            "${context.getString(R.string.bib_det_tamanho)}: " +
                Formatter.formatShortFileSize(context, item.tamanhoBytes)
        )
        add("${context.getString(R.string.lib_det_pasta)}: ${item.localizacao}")
        item.nomeArquivo?.let { add("${context.getString(R.string.lib_det_arquivo)}: $it") }
    }
    dialogos.mostrar(
        AlertDialog.Builder(context)
            .setTitle(item.nome)
            .setMessage(linhas.joinToString("\n"))
            .setPositiveButton(android.R.string.ok, null)
    )
}

internal fun formatarDuracaoResumoAudiobooks(context: Context, ms: Long): String {
    val totalSeg = ms / MS_PER_SECOND
    val horas = totalSeg / SECONDS_PER_HOUR
    val minutos = (totalSeg % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    return when {
        horas > 0 -> context.getString(R.string.stats_tempo_horas_minutos, horas, minutos)
        minutos > 0 -> context.getString(R.string.stats_tempo_minutos, minutos)
        else -> context.getString(R.string.stats_tempo_segundos, totalSeg)
    }
}
