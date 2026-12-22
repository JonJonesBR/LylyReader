package com.jonjonesbr.audiobookgen.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.util.expandirEmPaisagem
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import com.jonjonesbr.audiobookgen.util.marcarComoBotao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Marcador e destaque de um parágrafo pelo índice (ver [ReaderMarcacoesController.acoesPorIndice]). */
data class AcoesDeMarcacao(
    val temMarcador: (indice: Int) -> Boolean = { false },
    val alternarMarcador: (indice: Int) -> Unit = {},
    val destacar: (indice: Int, inicio: Int, fim: Int) -> Unit = { _, _, _ -> },
)

/**
 * Folha de ações do parágrafo tocado no "Ler sem áudio". Abrir a folha não toca, não copia nem grava nada.
 * Ela vale para o texto que estava na tela no toque: seleção, edição, alterações ou outro texto a fecham.
 */
class FolhaDoParagrafo(
    private val activity: AppCompatActivity,
    private val viewModel: ReaderViewModel,
    private val callbacks: Callbacks,
) {
    data class Callbacks(
        val obterCaminhoArquivo: () -> String,
        val ouvirDaqui: (indice: Int) -> Unit,
        val marcacoes: () -> AcoesDeMarcacao,
        val abrirPronuncia: () -> Unit,
    )

    private var folha: BottomSheetDialog? = null

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                folha?.dismiss()
                folha = null
            }
        })
    }

    fun mostrar(indice: Int) {
        val ocupada = folha?.isShowing == true || activity.isFinishing || emModoEspecial(viewModel.uiState.value)
        val texto = viewModel.textoEfetivo()?.takeIf { !ocupada && indice in it.paragrafos.indices } ?: return
        val caminho = callbacks.obterCaminhoArquivo()

        val dialogo = BottomSheetDialog(activity)
        val raiz = activity.layoutInflater.inflate(R.layout.bottom_sheet_paragrafo, null)
        dialogo.setContentView(raiz)
        dialogo.expandirEmPaisagem()
        dialogo.manterAcimaDaBarraDeNavegacao(raiz)

        /** Liga um item: fecha a folha e só age se o toque ainda vale. */
        fun item(id: Int, acao: (paragrafo: String) -> Unit) {
            val view = raiz.findViewById<TextView>(id)
            view.marcarComoBotao()
            view.setOnClickListener {
                dialogo.dismiss()
                paragrafoValido(indice, caminho, texto)?.let(acao)
            }
        }
        val marcacoes = callbacks.marcacoes()
        val marcado = marcacoes.temMarcador(indice)
        raiz.findViewById<TextView>(R.id.itemParagrafoMarcador).apply {
            setText(if (marcado) R.string.leitor_remover_marcador else R.string.leitor_adicionar_marcador)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                if (marcado) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_border, 0, 0, 0
            )
        }
        item(R.id.itemParagrafoOuvir) { callbacks.ouvirDaqui(indice) }
        item(R.id.itemParagrafoMarcador) { marcacoes.alternarMarcador(indice) }
        item(R.id.itemParagrafoDestacar) { marcacoes.destacar(indice, 0, it.length) }
        item(R.id.itemParagrafoPronuncia) { callbacks.abrirPronuncia() }
        item(R.id.itemParagrafoCopiar) { copiar(it) }

        val vigia = activity.lifecycleScope.launch {
            viewModel.uiState.first { emModoEspecial(it) || (it.textoLimpo ?: it.texto) !== texto }
            dialogo.dismiss()
        }
        dialogo.setOnDismissListener {
            vigia.cancel()
            if (folha === dialogo) folha = null
        }
        folha = dialogo
        dialogo.show()
    }

    private fun emModoEspecial(estado: ReaderUiState) =
        estado.selecaoInicio != null || estado.modoEdicao || estado.mostrandoAlteracoes

    /** Texto do parágrafo na hora da ação; nulo se o livro, o texto ou o modo mudaram desde o toque. */
    private fun paragrafoValido(indice: Int, caminho: String, texto: TextoExtraido): String? {
        val vale = !activity.isFinishing && callbacks.obterCaminhoArquivo() == caminho &&
            viewModel.textoEfetivo() === texto && !emModoEspecial(viewModel.uiState.value)
        return if (vale) texto.paragrafos.getOrNull(indice)?.texto else null
    }

    private fun copiar(paragrafo: String) {
        val area = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        area.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.app_name), paragrafo))
        // Do Android 13 em diante o próprio sistema avisa que copiou.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(activity, R.string.toast_copiado_area_transferencia, Toast.LENGTH_SHORT).show()
        }
    }
}
