package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.NarracaoV3

/** Mesma edição em Ajustes e na leitura. Cancelar não muda o perfil, nem durante o arraste. */
internal class DialogoNarracaoV3(private val activity: AppCompatActivity) {
    private val prefs = AppPrefs(activity)
    private val margem = (MARGEM_DP * activity.resources.displayMetrics.density).toInt()
    private val controles = coluna()
    private val brasileiro = opcao(R.string.st3_br)
    private val original = opcao(R.string.st3_original)

    fun abrir(aoMudar: () -> Unit = {}) {
        val atual = prefs.narracaoV3
        val opcoes = RadioGroup(activity).apply {
            addView(brasileiro)
            addView(original)
            setOnCheckedChangeListener { _, id ->
                controles.visibility = if (id == brasileiro.id) View.VISIBLE else View.GONE
            }
            check(if (atual.brasileira) brasileiro.id else original.id)
        }
        val contexto = controle(R.string.st3_contexto, NarracaoV3.CONTEXTO_MIN..NarracaoV3.CONTEXTO_MAX, atual.contexto)
        val pausa = controle(R.string.st3_pausa, NarracaoV3.PAUSA_MIN..NarracaoV3.PAUSA_MAX, atual.pausaMs)
        controles.addView(TextView(activity).apply { setText(R.string.st3_dica) })
        controles.addView(Button(activity).apply {
            setText(R.string.st3_restaurar)
            setOnClickListener {
                contexto.progress = NarracaoV3.CONTEXTO_MAX
                pausa.progress = NarracaoV3.PAUSA_PADRAO
            }
        })
        val coluna = coluna().apply {
            setPadding(margem, 0, margem, margem)
            addView(opcoes)
            addView(TextView(activity).apply { setText(R.string.st3_escopo) })
            addView(controles)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.st3_titulo)
            .setView(ScrollView(activity).apply { addView(coluna) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val ajuste = NarracaoV3(brasileiro.isChecked, contexto.progress, pausa.progress)
                if (atual != ajuste) {
                    prefs.narracaoV3 = ajuste
                    aoMudar()
                }
            }.show()
    }

    private fun coluna() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun opcao(rotulo: Int) = RadioButton(activity).apply {
        id = View.generateViewId()
        setText(rotulo)
    }

    private fun controle(rotulo: Int, faixa: IntRange, atual: Int): SeekBar {
        val valor = TextView(activity).apply { setPadding(0, margem, 0, 0) }
        val barra = SeekBar(activity).apply {
            min = faixa.first
            max = faixa.last
            progress = atual
            minimumHeight = (ALTURA_DP * resources.displayMetrics.density).toInt()
        }
        fun mostrar(n: Int) {
            valor.text = activity.getString(rotulo, n)
            barra.contentDescription = valor.text
        }
        mostrar(atual)
        barra.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = mostrar(progress)
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        controles.addView(valor)
        controles.addView(barra)
        controles.addView(LinearLayout(activity).apply {
            addView(TextView(activity).apply { text = faixa.first.toString() })
            addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(TextView(activity).apply { text = faixa.last.toString() })
        })
        return barra
    }

    private companion object {
        const val MARGEM_DP = 20
        const val ALTURA_DP = 48
    }
}
