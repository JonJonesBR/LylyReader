package com.jonjonesbr.audiobookgen.ui

import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.jonjonesbr.audiobookgen.R

private const val MARGEM_DP = 20
private const val ALVO_DP = 48

/**
 * Palavras de um parágrafo como chips, para escolher qual ganha pronúncia. Só cria o diálogo: quem chama o mostra.
 */
fun criarDialogoDePalavras(
    activity: AppCompatActivity,
    palavras: List<String>,
    aoEscolher: (palavra: String) -> Unit,
    aoAbrirDicionario: () -> Unit,
): AlertDialog {
    val densidade = activity.resources.displayMetrics.density
    val margem = (MARGEM_DP * densidade).toInt()
    val grupo = ChipGroup(activity).apply { setPadding(margem, margem / 2, margem, 0) }
    val dialogo = AlertDialog.Builder(activity)
        .setTitle(R.string.leitor_pronuncia_escolher_palavra)
        .setView(ScrollView(activity).apply { addView(grupo) })
        .setPositiveButton(R.string.acao_dicionario_pronuncia) { _, _ -> aoAbrirDicionario() }
        .setNegativeButton(R.string.btn_cancelar, null)
        .create()
    palavras.forEach { palavra ->
        grupo.addView(Chip(activity).apply {
            text = palavra
            chipMinHeight = ALVO_DP * densidade
            setOnClickListener {
                dialogo.dismiss()
                aoEscolher(palavra)
            }
        })
    }
    return dialogo
}
