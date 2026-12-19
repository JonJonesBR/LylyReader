package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.text.InputFilter
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R

private const val TAMANHO_NOME = 48

internal class PerfisDialog(
    private val activity: AppCompatActivity,
    private val titulo: Int,
    grupo: String,
    private val capturar: () -> String,
    private val aplicar: (String) -> Unit
) {
    private val prefs = activity.getSharedPreferences("perfis_$grupo", Context.MODE_PRIVATE)

    fun abrir() {
        val nomes = prefs.all.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)
        val itens = listOf(activity.getString(R.string.perfil_guardar)) + nomes
        activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(titulo)
                .setItems(itens.toTypedArray()) { _, indice ->
                    if (indice == 0) salvar() else escolher(itens[indice])
                }.setNegativeButton(android.R.string.cancel, null)
        )
    }

    private fun salvar() {
        val nome = EditText(activity).apply {
            hint = activity.getString(R.string.perfil_nome)
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(TAMANHO_NOME))
        }
        val dialogo = activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(R.string.perfil_guardar)
                .setView(nome).setPositiveButton(R.string.bookmark_dialog_salvar, null)
                .setNegativeButton(android.R.string.cancel, null)
        )
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val chave = nome.text.toString().trim()
            if (chave.isEmpty() || prefs.contains(chave)) {
                nome.error = activity.getString(R.string.perfil_nome_novo)
            } else {
                prefs.edit().putString(chave, capturar()).apply()
                dialogo.dismiss()
            }
        }
    }

    private fun escolher(nome: String) {
        activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(nome)
                .setPositiveButton(R.string.perfil_aplicar) { _, _ ->
                    runCatching { aplicar(requireNotNull(prefs.getString(nome, null))) }.onFailure {
                        Toast.makeText(activity, R.string.perfil_erro, Toast.LENGTH_LONG).show()
                    }
                }.setNeutralButton(R.string.logs_btn_excluir) { _, _ ->
                    activity.mostrarDialogo(
                        AlertDialog.Builder(activity).setTitle(activity.getString(R.string.perfil_apagar, nome))
                            .setPositiveButton(R.string.logs_btn_excluir) { _, _ -> prefs.edit().remove(nome).apply() }
                            .setNegativeButton(android.R.string.cancel, null)
                    )
                }.setNegativeButton(android.R.string.cancel, null)
        )
    }
}
