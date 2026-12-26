package com.jonjonesbr.audiobookgen.ui

import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos

/** A prévia identifica os extremos mesmo quando a numeração do livro não coincide com a do sumário. */
internal fun mostrarIntervalo(
    activity: AppCompatActivity,
    dialogos: DialogosAbertos,
    capitulos: List<Capitulo>,
    atual: Int,
    aoMarcar: (IntRange) -> Unit
) {
    val view = activity.layoutInflater.inflate(R.layout.dialog_intervalo_capitulos, null)
    val de = view.findViewById<EditText>(R.id.etIntervaloDe)
    val ate = view.findViewById<EditText>(R.id.etIntervaloAte)
    val previa = view.findViewById<TextView>(R.id.tvIntervaloPrevia)
    val total = capitulos.size
    view.findViewById<TextView>(R.id.tvIntervaloDica).text =
        activity.getString(R.string.capitulos_intervalo_dica, total)
    de.setText((atual + 1).coerceIn(1, total).toString())
    fun intervalo() = NavegacaoCapitulos.intervalo(de.text.toString(), ate.text.toString(), total)
    fun rotulo(indice: Int): String {
        val titulo = NavegacaoCapitulos.tituloLimpo(capitulos[indice].titulo)
        return activity.getString(R.string.capitulo_barra, indice + 1, total, titulo)
    }
    val dialogo = dialogos.mostrar(
        AlertDialog.Builder(activity)
            .setTitle(R.string.capitulos_intervalo)
            .setView(view)
            .setNegativeButton(R.string.btn_cancelar, null)
            .setPositiveButton(R.string.capitulos_marcar) { _, _ -> intervalo()?.let(aoMarcar) }
    )
    fun atualizar() {
        val indices = intervalo()
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = indices != null
        previa.text = when {
            de.text.isEmpty() || ate.text.isEmpty() -> ""
            indices == null -> activity.getString(R.string.capitulos_intervalo_invalido, total)
            indices.first == indices.last -> rotulo(indices.first)
            else -> rotulo(indices.first) + "\n" + rotulo(indices.last)
        }
    }
    de.doAfterTextChanged { atualizar() }
    ate.doAfterTextChanged { atualizar() }
    atualizar()
}
