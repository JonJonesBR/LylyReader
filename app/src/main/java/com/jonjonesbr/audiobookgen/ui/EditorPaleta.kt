package com.jonjonesbr.audiobookgen.ui

import android.text.InputFilter
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.PaletaFavorita
import com.jonjonesbr.audiobookgen.util.dpToPx

internal const val MARGEM_CORES_DP = 16

internal fun AppCompatActivity.coluna() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    val margem = context.dpToPx(MARGEM_CORES_DP)
    setPadding(margem, 0, margem, 0)
}

internal fun LinearLayout.acao(titulo: Int, clicar: () -> Unit): MaterialButton =
    MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).also {
        it.setText(titulo)
        it.isAllCaps = false
        it.setOnClickListener { clicar() }
        addView(it, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

internal abstract class EditorPaleta(protected val activity: AppCompatActivity, private val app: Boolean) {
    protected val prefs = AppPrefs(activity)
    protected val conteudo = activity.coluna()
    private val favoritas = activity.coluna()
    private lateinit var salvar: MaterialButton

    protected abstract fun atual(nome: String): PaletaFavorita
    protected abstract fun carregar(paleta: PaletaFavorita)
    protected abstract fun restaurar()
    protected abstract fun aplicar()

    protected fun mostrar(titulo: Int) {
        conteudo.acao(R.string.cores_restaurar) { restaurar() }
        salvar = conteudo.acao(R.string.cores_favoritar) { nomear() }
        conteudo.addView(favoritas)
        listar()
        AlertDialog.Builder(activity).setTitle(titulo)
            .setView(ScrollView(activity).apply { addView(conteudo) })
            .setPositiveButton(R.string.perfil_aplicar) { _, _ -> aplicar() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun nomear() {
        val campo = EditText(activity).apply {
            setSingleLine()
            setHint(R.string.perfil_nome)
            filters = arrayOf(InputFilter.LengthFilter(PaletaFavorita.MAX_NOME))
        }
        val dialogo = AlertDialog.Builder(activity).setTitle(R.string.cores_favoritar)
            .setView(activity.coluna().apply { addView(campo) })
            .setPositiveButton(R.string.bookmark_dialog_salvar) { _, _ ->
                prefs.paletasFavoritas = prefs.paletasFavoritas + atual(campo.text.toString().trim())
                listar()
                Toast.makeText(activity, R.string.cores_salva, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        val botao = dialogo.getButton(AlertDialog.BUTTON_POSITIVE)
        botao.isEnabled = false
        val nomes = minhas().map { it.nome }
        campo.doAfterTextChanged {
            val nome = it.toString().trim()
            botao.isEnabled = nome.isNotEmpty() && nome !in nomes
            campo.error = if (nome in nomes) activity.getString(R.string.perfil_nome_novo) else null
        }
    }

    private fun minhas() = prefs.paletasFavoritas.filter { (it.app != null) == app }

    private fun listar() {
        salvar.isEnabled = prefs.paletasFavoritas.size < PaletaFavorita.LIMITE
        favoritas.removeAllViews()
        val lista = minhas()
        if (lista.isEmpty()) return
        favoritas.addView(TextView(activity).apply { setText(R.string.cores_favoritas) })
        lista.forEach { paleta ->
            val linha = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            val nome = linha.acao(R.string.perfil_aplicar) {
                carregar(paleta)
                (conteudo.parent as? ScrollView)?.smoothScrollTo(0, 0)
            }
            nome.text = paleta.nome
            nome.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            val apagar = linha.acao(R.string.logs_btn_excluir) { confirmarExclusao(paleta) }
            apagar.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            favoritas.addView(linha)
        }
    }

    private fun confirmarExclusao(paleta: PaletaFavorita) {
        AlertDialog.Builder(activity).setMessage(activity.getString(R.string.perfil_apagar, paleta.nome))
            .setPositiveButton(R.string.logs_btn_excluir) { _, _ ->
                prefs.paletasFavoritas = prefs.paletasFavoritas - paleta
                listar()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
