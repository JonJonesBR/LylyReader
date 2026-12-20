package com.jonjonesbr.audiobookgen.ui

import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.domain.AbaBiblioteca
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import kotlinx.coroutines.launch

internal const val MAX_NOME_COLECAO = 48

internal class ColecoesBiblioteca(
    private val tela: MeusLivrosActivity,
    private val dialogos: DialogosAbertos,
    private val carregar: () -> Unit,
    private val aoAtualizarAbas: (Boolean) -> Unit = {},
) {
    private var colecoes = emptyList<String>()
    var colecao: String? = null

    private fun AlertDialog.Builder.exibir() = dialogos.mostrar(this)

    fun alternarFavorito(livro: LivroBiblioteca) {
        organizar(livro) { it.copy(favorito = !it.favorito) }
    }

    fun atualizarColecoes(lista: List<LivroBiblioteca>) {
        val nomes = lista.mapNotNull { it.colecao }.distinct().sorted()
        val ativa = colecao
        val ativaRemovida = ativa != null && ativa !in nomes
        if (nomes == colecoes && !ativaRemovida) return
        val tabs = tela.findViewById<TabLayout>(R.id.tabsBib)
        aoAtualizarAbas(true)
        try {
            if (ativa != null) tabs.getTabAt(0)?.select()
            val fixas = AbaBiblioteca.values().size
            while (tabs.tabCount > fixas) tabs.removeTabAt(tabs.tabCount - 1)
            colecoes = nomes
            nomes.forEach { nome ->
                val rotulo = tela.getString(R.string.bib_colecao_nome, nome)
                val tab = tabs.newTab().setText(rotulo).setTag(nome)
                tabs.addTab(tab, nome == ativa)
            }
            if (ativaRemovida) colecao = null
        } finally {
            aoAtualizarAbas(false)
        }
    }

    private fun organizar(livro: LivroBiblioteca, alterar: (LivroBiblioteca) -> LivroBiblioteca) {
        tela.lifecycleScope.launch {
            try {
                BibliotecaStore.organizar(tela.applicationContext, livro.id, alterar)
                carregar()
            } catch (_: java.io.IOException) {
                Toast.makeText(tela, R.string.bib_erro_organizar, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun escolherColecao(livro: LivroBiblioteca) {
        val nomes = colecoes
        val opcoes = nomes + tela.getString(R.string.bib_nova_colecao)
        AlertDialog.Builder(tela)
            .setTitle(R.string.bib_colecao)
            .setSingleChoiceItems(opcoes.toTypedArray(), nomes.indexOf(livro.colecao.orEmpty())) { dialog, indice ->
                dialog.dismiss()
                if (indice == nomes.size) novaColecao(livro)
                else organizar(livro) { it.copy(colecao = nomes[indice]) }
            }
            .setNeutralButton(R.string.bib_sem_colecao) { _, _ -> organizar(livro) { it.copy(colecao = null) } }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }

    private fun novaColecao(livro: LivroBiblioteca) {
        val campo = EditText(tela).apply {
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(MAX_NOME_COLECAO))
            hint = tela.getString(R.string.bib_nova_colecao)
        }
        AlertDialog.Builder(tela).setTitle(R.string.bib_nova_colecao).setView(campo)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val nome = campo.text.toString().trim()
                if (nome.isNotEmpty()) organizar(livro) { it.copy(colecao = nome) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .exibir()
    }
}
