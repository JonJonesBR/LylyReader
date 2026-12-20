package com.jonjonesbr.audiobookgen.ui

import android.text.InputFilter
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.GrupoPerfil
import com.jonjonesbr.audiobookgen.data.MAX_NOME_PERFIL
import com.jonjonesbr.audiobookgen.data.PerfisSalvosStore

internal class PerfisDialog(
    private val activity: AppCompatActivity,
    private val titulo: Int,
    private val grupo: GrupoPerfil,
    private val capturar: () -> String,
    private val aplicar: (String) -> Unit
) {
    fun abrir() {
        val nomes = PerfisSalvosStore.nomes(activity, grupo)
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
            filters = arrayOf(InputFilter.LengthFilter(MAX_NOME_PERFIL))
        }
        val dialogo = activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(R.string.perfil_guardar)
                .setView(nome).setPositiveButton(R.string.bookmark_dialog_salvar, null)
                .setNegativeButton(android.R.string.cancel, null)
        )
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val chave = nome.text.toString().trim()
            if (!PerfisSalvosStore.salvar(activity, grupo, chave, capturar())) {
                nome.error = activity.getString(R.string.perfil_nome_novo)
            } else {
                dialogo.dismiss()
            }
        }
    }

    private fun escolher(nome: String) {
        activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(nome)
                .setPositiveButton(R.string.perfil_aplicar) { _, _ ->
                    runCatching { aplicar(requireNotNull(PerfisSalvosStore.ler(activity, grupo, nome))) }.onFailure {
                        Toast.makeText(activity, R.string.perfil_erro, Toast.LENGTH_LONG).show()
                    }
                }.setNeutralButton(R.string.logs_btn_excluir) { _, _ ->
                    activity.mostrarDialogo(
                        AlertDialog.Builder(activity).setTitle(activity.getString(R.string.perfil_apagar, nome))
                            .setPositiveButton(R.string.logs_btn_excluir) { _, _ ->
                                PerfisSalvosStore.remover(activity, grupo, nome)
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                    )
                }.setNegativeButton(android.R.string.cancel, null)
        )
    }
}
