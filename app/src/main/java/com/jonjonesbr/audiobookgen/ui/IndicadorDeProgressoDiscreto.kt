package com.jonjonesbr.audiobookgen.ui

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.ProgressoDiscreto
import com.jonjonesbr.audiobookgen.domain.SituacaoDoProgresso
import com.jonjonesbr.audiobookgen.domain.margemDoProgressoDiscreto
import com.jonjonesbr.audiobookgen.domain.progressoDiscreto

/**
 * Percentual lido na margem de baixo quando as barras estão ocultas (regra em [progressoDiscreto]). Não recebe toque
 * nem anuncia nada. O valor vem do ReaderCapitulosController, o mesmo da barra do capítulo; aqui só se acompanha o
 * que está à vista, a cada layout da janela.
 */
internal class IndicadorDeProgressoDiscreto(
    activity: AppCompatActivity,
    private val lista: RecyclerViewParagrafos,
    private val aoFaltarPercentual: () -> Unit,
) {
    private val texto: TextView = activity.findViewById(R.id.tvProgressoDiscreto)
    private val cabecalho: View = activity.findViewById(R.id.cabecalhoDoLeitor)
    private val painel: View = activity.findViewById(R.id.layoutGuidedPlayer)
    private val miniPlayer: View? = activity.findViewById(R.id.miniPlayerRoot)
    private val barraDeTexto: View = activity.findViewById(R.id.barraSelecaoTexto)
    private var mostrado: Int? = null

    /** Percentual lido do livro; nulo sem texto. */
    var percentual: Int? = null
        set(valor) {
            field = valor
            aplicar()
        }

    private val aCadaLayout = ViewTreeObserver.OnGlobalLayoutListener {
        // Ao abrir, a lista pode ter sido desenhada depois da última conta do percentual.
        if (percentual == null && lista.childCount > 0 && cabecalho.visibility != View.VISIBLE) {
            aoFaltarPercentual()
        }
        aplicar()
    }

    init {
        lista.viewTreeObserver.addOnGlobalLayoutListener(aCadaLayout)
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (lista.viewTreeObserver.isAlive) lista.viewTreeObserver.removeOnGlobalLayoutListener(aCadaLayout)
            }
        })
    }

    /** Só atribui o que mudou: roda a cada layout, e cada mudança pede outro. */
    private fun aplicar() {
        val valor = percentual
        if (valor != null && valor != mostrado) {
            mostrado = valor
            texto.text = texto.context.getString(R.string.progresso_leitura_sem_tempo, valor)
        }
        val estado = progressoDiscreto(
            SituacaoDoProgresso(
                temPercentual = valor != null && lista.visibility == View.VISIBLE,
                cabecalhoVisivel = cabecalho.visibility == View.VISIBLE,
                painelDaGuiadaVisivel = painel.visibility != View.GONE,
                miniPlayerVisivel = miniPlayer?.visibility == View.VISIBLE,
                selecaoAberta = barraDeTexto.visibility == View.VISIBLE || lista.selecaoDeTextoAberta,
            ),
        )
        val visibilidade = when (estado) {
            ProgressoDiscreto.MOSTRAR -> View.VISIBLE
            ProgressoDiscreto.SEGURAR -> View.INVISIBLE
            ProgressoDiscreto.TIRAR -> View.GONE
        }
        if (texto.visibility != visibilidade) texto.visibility = visibilidade
        val params = lista.layoutParams as ViewGroup.MarginLayoutParams
        val margem = margemDoProgressoDiscreto(
            estado = estado,
            paginas = lista.paginacao?.ativa == true,
            atual = params.bottomMargin,
            faixa = texto.layoutParams.height,
        )
        if (params.bottomMargin != margem) {
            params.bottomMargin = margem
            lista.layoutParams = params
        }
    }
}
