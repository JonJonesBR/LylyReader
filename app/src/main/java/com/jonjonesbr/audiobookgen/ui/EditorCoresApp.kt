package com.jonjonesbr.audiobookgen.ui

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.CoresApp
import com.jonjonesbr.audiobookgen.domain.PaletaFavorita
import com.jonjonesbr.audiobookgen.domain.TomApp
import com.jonjonesbr.audiobookgen.util.ThemePrefs
import com.jonjonesbr.audiobookgen.util.aplicarTons
import com.jonjonesbr.audiobookgen.util.dpToPx

private const val ALTURA_MENU_DP = 48

internal class EditorCoresApp(activity: AppCompatActivity) : EditorPaleta(activity, true) {
    private var cores = prefs.coresApp
    private val fundo = activity.coluna()
    private val menu = TextView(activity).apply {
        setText(R.string.cores_superficie)
        gravity = Gravity.CENTER
        minHeight = activity.dpToPx(ALTURA_MENU_DP)
    }
    private val exemplo = MaterialButton(activity).apply {
        setText(R.string.cores_acento)
        isClickable = false
    }
    private val acento = conteudo.acao(R.string.cores_acento) {
        escolher(R.string.cores_acento, cores.acento) { cores.copy(acento = it) }
    }
    private val menus = conteudo.acao(R.string.cores_superficie) {
        escolher(R.string.cores_superficie, cores.menus) { cores.copy(menus = it) }
    }
    private val papel = conteudo.acao(R.string.cores_fundo) {
        escolher(R.string.cores_fundo, cores.fundo) { cores.copy(fundo = it) }
    }

    fun abrir() {
        val pad = activity.dpToPx(MARGEM_CORES_DP)
        fundo.setPadding(pad, pad, pad, pad)
        fundo.addView(menu)
        fundo.addView(exemplo)
        conteudo.addView(fundo, 0)
        atualizar()
        mostrar(R.string.cores_app)
    }

    private fun escolher(titulo: Int, atual: TomApp, trocar: (TomApp) -> CoresApp) {
        val nomes = TomApp.entries.map { nome(it) }.toTypedArray()
        AlertDialog.Builder(activity).setTitle(titulo)
            .setSingleChoiceItems(nomes, atual.ordinal) { dialogo, indice ->
                cores = trocar(TomApp.entries[indice])
                atualizar()
                dialogo.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun nome(tom: TomApp) = activity.getString(when (tom) {
        TomApp.PADRAO -> R.string.cor_destaque_padrao
        TomApp.ROXO -> R.string.cor_destaque_roxo
        TomApp.AZUL -> R.string.cor_destaque_azul
        TomApp.VERDE -> R.string.cor_destaque_verde
        TomApp.ROSA -> R.string.cor_destaque_rosa
        TomApp.LARANJA -> R.string.cor_destaque_laranja
        TomApp.TURQUESA -> R.string.cores_turquesa
    })

    private fun atualizar() {
        val tema = activity.resources.newTheme().apply {
            applyStyle(R.style.AppTheme, true)
            if (ThemePrefs.load(activity) == ThemePrefs.PAPEL) applyStyle(R.style.AppTheme_Papel, true)
            aplicarTons(cores)
        }
        fun cor(attr: Int) = TypedValue().also { tema.resolveAttribute(attr, it, true) }.data
        fundo.setBackgroundColor(cor(R.attr.lylyFundo))
        menu.setBackgroundColor(cor(R.attr.lylyBarraNavegacao))
        menu.setTextColor(cor(R.attr.lylyTexto))
        exemplo.backgroundTintList = ColorStateList.valueOf(cor(androidx.appcompat.R.attr.colorPrimary))
        exemplo.setTextColor(cor(com.google.android.material.R.attr.colorOnPrimary))
        acento.rotulo(R.string.cores_acento, nome(cores.acento))
        menus.rotulo(R.string.cores_superficie, nome(cores.menus))
        papel.rotulo(R.string.cores_fundo, nome(cores.fundo))
    }

    override fun atual(nome: String) = PaletaFavorita(nome, app = cores)

    override fun carregar(paleta: PaletaFavorita) {
        cores = paleta.app ?: return
        atualizar()
    }

    override fun restaurar() {
        cores = CoresApp()
        atualizar()
    }

    override fun aplicar() {
        if (cores != prefs.coresApp) {
            prefs.coresApp = cores
            activity.recreate()
        }
    }
}

internal fun TextView.rotulo(titulo: Int, valor: String) {
    text = listOf(context.getString(titulo), valor).joinToString(" · ")
}
