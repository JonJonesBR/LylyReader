package com.jonjonesbr.audiobookgen.ui

import android.os.Bundle
import android.text.InputFilter
import android.view.View
import android.widget.Button
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R

private const val LIMITE_TRECHO = 300
private const val LINHAS_TRECHO = 5
internal const val RITMO_COMPARACAO = 100
internal const val TRECHO_INICIAL = "trecho_inicial"
internal const val TRECHO_FIXO = "trecho_fixo"

internal fun trechoParaComparar(texto: String?): String? =
    texto?.trim()?.takeIf { it.isNotEmpty() }?.let { cortarNoFimDeFrase(it, LIMITE_TRECHO) }

// A prévia pode chegar pelo callback direto ou pelo fragment result após rotação.
internal fun AppCompatActivity.comparacaoAtual(): String? =
    supportFragmentManager.fragments.filterIsInstance<VoiceBottomSheet>()
        .lastOrNull { it.view != null }?.comparador?.trecho

internal class ComparadorDeVozes {
    var trecho: String? = null
        private set
    private var dialogo: AlertDialog? = null

    fun restaurarArgumentos(args: Bundle?) { trecho = args?.getString(TRECHO_FIXO) }

    fun salvar(bundle: Bundle) = bundle.putString(TRECHO_FIXO, trecho)

    fun fechar() {
        dialogo?.dismiss()
        dialogo = null
    }

    fun configurar(view: View, inicial: String?, estado: Bundle?, parar: () -> Unit) {
        if (inicial == null) return
        if (estado != null) trecho = estado.getString(TRECHO_FIXO)
        val botao = view.findViewById<Button>(R.id.btnCompararVozes)
        botao.visibility = View.VISIBLE
        fun aplicar(texto: String?) {
            trecho = texto
            botao.setText(if (texto == null) R.string.comparar_vozes else R.string.comparando_vozes)
        }
        aplicar(trecho)
        botao.setOnClickListener {
            parar()
            val campo = EditText(view.context).apply {
                filters = arrayOf(InputFilter.LengthFilter(LIMITE_TRECHO))
                maxLines = LINHAS_TRECHO
                hint = context.getString(R.string.comparar_trecho)
                setText(trecho ?: inicial)
            }
            dialogo = AlertDialog.Builder(view.context)
                .setTitle(R.string.comparar_vozes)
                .setMessage(R.string.comparar_aviso)
                .setView(campo)
                .setPositiveButton(R.string.comparar_usar) { _, _ ->
                    aplicar(trechoParaComparar(campo.text.toString()))
                }
                .setNeutralButton(R.string.comparar_desativar) { _, _ -> aplicar(null) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }
}
