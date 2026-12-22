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
/** Pede para abrir a revisão do trecho assim que a lista aparecer (veio de uma seleção de texto). */
internal const val REVISAR_TRECHO = "revisar_trecho"
private const val JUNTADOR = 0x200D
private const val TOM_DE_PELE_INICIAL = 0x1F3FB
private const val TOM_DE_PELE_FINAL = 0x1F3FF
private const val ETIQUETA_INICIAL = 0xE0020
private const val ETIQUETA_FINAL = 0xE007F
private const val BANDEIRA_INICIAL = 0x1F1E6
private const val BANDEIRA_FINAL = 0x1F1FF

internal fun trechoParaComparar(texto: String?): String? =
    texto?.trim()?.takeIf { it.isNotEmpty() }?.let { cortarNoFimDeFrase(it, LIMITE_TRECHO) }

/** Trecho que o campo da comparação mostra: a seleção explícita, depois o visível e por fim a amostra em cache. */
internal fun trechoInicialDaComparacao(selecao: String?, visivel: () -> String?, cache: String?): String =
    trechoParaComparar(selecao) ?: trechoParaComparar(visivel()) ?: cache.orEmpty()

/** Maior posição até [limite] em que dá para cortar [texto] sem partir emoji nem letra com acento combinado. */
internal fun corteSemPartirCaractere(texto: String, limite: Int): Int {
    var i = limite.coerceIn(0, texto.length)
    while (i > 0 && i < texto.length && parteCaractere(texto, i)) i--
    return i
}

private fun parteCaractere(texto: String, i: Int): Boolean {
    val meioDoPar = texto[i].isLowSurrogate() && texto[i - 1].isHighSurrogate()
    return meioDoPar || estendeCaractere(texto.codePointAt(i)) || texto.codePointBefore(i) == JUNTADOR ||
        meioDeBandeira(texto, i)
}

private fun estendeCaractere(codigo: Int): Boolean {
    val tipo = Character.getType(codigo)
    val marca = tipo == Character.NON_SPACING_MARK.toInt() || tipo == Character.ENCLOSING_MARK.toInt() ||
        tipo == Character.COMBINING_SPACING_MARK.toInt()
    return marca || codigo == JUNTADOR || codigo in TOM_DE_PELE_INICIAL..TOM_DE_PELE_FINAL ||
        codigo in ETIQUETA_INICIAL..ETIQUETA_FINAL
}

/** Bandeira são dois indicadores regionais: não corta entre os dois de um par. */
private fun meioDeBandeira(texto: String, i: Int): Boolean {
    val indicador = BANDEIRA_INICIAL..BANDEIRA_FINAL
    if (texto.codePointAt(i) !in indicador) return false
    var antes = 0
    var j = i
    while (j > 0 && texto.codePointBefore(j) in indicador) {
        j -= Character.charCount(texto.codePointBefore(j))
        antes++
    }
    return antes % 2 == 1
}

// A prévia pode chegar pelo callback direto ou pelo fragment result após rotação.
internal fun AppCompatActivity.comparacaoAtual(): String? =
    supportFragmentManager.fragments.filterIsInstance<VoiceBottomSheet>()
        .lastOrNull { it.view != null }?.comparador?.trecho

internal class ComparadorDeVozes {
    var trecho: String? = null
        private set
    private var dialogo: AlertDialog? = null
    private var revisar = false

    fun restaurarArgumentos(args: Bundle?) {
        trecho = args?.getString(TRECHO_FIXO)
        revisar = args?.getBoolean(REVISAR_TRECHO) == true
    }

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
                .setPositiveButton(R.string.comparar_usar, null)
                .setNeutralButton(R.string.comparar_desativar) { _, _ -> aplicar(null) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
                .also { aberto -> confirmarTrecho(aberto, campo, ::aplicar) }
        }
        // Só na primeira abertura (no giro, o trecho já está salvo). Por post: a revisão fica por cima da lista.
        if (revisar && estado == null) botao.post { botao.performClick() }
    }

    /** "Usar trecho" com o campo vazio não fecha: pede a revisão. */
    private fun confirmarTrecho(aberto: AlertDialog, campo: EditText, aplicar: (String?) -> Unit) {
        aberto.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val texto = trechoParaComparar(campo.text.toString())
            if (texto == null) {
                campo.error = campo.context.getString(R.string.comparar_vazio)
            } else {
                aplicar(texto)
                aberto.dismiss()
            }
        }
    }
}
