package com.jonjonesbr.audiobookgen.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.tabs.TabLayout
import com.jonjonesbr.audiobookgen.domain.AbaBiblioteca

private const val ESTADO_ABA = "bib_aba"
private const val ESTADO_COLECAO = "bib_colecao"
private const val ESTADO_BUSCANDO = "bib_buscando"
private const val ESTADO_CONSULTA = "bib_consulta"

/** Estado de filtro e busca salvo entre recriações da [MeusLivrosActivity]. */
internal data class EstadoFiltroBiblioteca(
    val aba: AbaBiblioteca,
    val colecao: String?,
    val buscando: Boolean,
    val consulta: String,
) {
    fun salvarEm(outState: Bundle) {
        outState.putString(ESTADO_ABA, aba.name)
        outState.putString(ESTADO_COLECAO, colecao)
        outState.putBoolean(ESTADO_BUSCANDO, buscando)
        outState.putString(ESTADO_CONSULTA, consulta)
    }

    companion object {
        fun restaurarDe(savedInstanceState: Bundle?): EstadoFiltroBiblioteca? {
            if (savedInstanceState == null) return null
            val nomeAba = savedInstanceState.getString(ESTADO_ABA)
            val aba = AbaBiblioteca.values().firstOrNull { it.name == nomeAba } ?: AbaBiblioteca.TODOS
            return EstadoFiltroBiblioteca(
                aba = aba,
                colecao = savedInstanceState.getString(ESTADO_COLECAO),
                buscando = savedInstanceState.getBoolean(ESTADO_BUSCANDO, false),
                consulta = savedInstanceState.getString(ESTADO_CONSULTA).orEmpty(),
            )
        }
    }
}

/**
 * Seleciona em [tabs] a aba correspondente a [pendente] (por tag de coleção ou posição da aba fixa).
 * Se a coleção não existir mais, seleciona [AbaBiblioteca.TODOS] sem alterar a consulta.
 */
internal fun aplicarAbaRestaurada(
    tabs: TabLayout,
    pendente: EstadoFiltroBiblioteca,
): Pair<AbaBiblioteca, String?> {
    val idxColecao = pendente.colecao?.let { nome ->
        (0 until tabs.tabCount).firstOrNull { tabs.getTabAt(it)?.tag == nome }
    }
    return when {
        idxColecao != null -> {
            tabs.getTabAt(idxColecao)?.select()
            AbaBiblioteca.TODOS to pendente.colecao
        }
        pendente.colecao != null -> {
            tabs.getTabAt(AbaBiblioteca.TODOS.ordinal)?.select()
            AbaBiblioteca.TODOS to null
        }
        else -> {
            tabs.getTabAt(pendente.aba.ordinal)?.select()
            pendente.aba to null
        }
    }
}

internal fun aplicarBuscaRestaurada(
    pendente: EstadoFiltroBiblioteca,
    tvTitulo: TextView,
    etBusca: EditText,
): Boolean {
    val buscando = pendente.buscando || pendente.consulta.isNotEmpty()
    tvTitulo.visibility = if (buscando) View.GONE else View.VISIBLE
    etBusca.visibility = if (buscando) View.VISIBLE else View.GONE
    if (etBusca.text?.toString().orEmpty() != pendente.consulta) etBusca.setText(pendente.consulta)
    return buscando
}

internal fun aplicarAbaComListenerSilenciado(
    tabs: TabLayout,
    pendente: EstadoFiltroBiblioteca,
    setAtualizando: (Boolean) -> Unit,
): Pair<AbaBiblioteca, String?> {
    setAtualizando(true)
    return try {
        aplicarAbaRestaurada(tabs, pendente)
    } finally {
        setAtualizando(false)
    }
}
