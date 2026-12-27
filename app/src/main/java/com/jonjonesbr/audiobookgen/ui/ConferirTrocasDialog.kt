package com.jonjonesbr.audiobookgen.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.AgrupadorDeTrocas
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.TextoNarravelDoLivro
import com.jonjonesbr.audiobookgen.domain.TrocaAgrupada
import com.jonjonesbr.audiobookgen.domain.formatarLinhaTroca
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Revisa a fala do narrador com os ajustes atuais do painel de geração. */
internal class ConferirTrocasDialog(
    private val activity: AppCompatActivity,
    private val pedido: PedidoDePreviaDoInicio
) : DefaultLifecycleObserver {
    private val inflater = LayoutInflater.from(activity)
    private val vista = inflater.inflate(R.layout.dialog_conferir_trocas, null)
    private val estado = vista.findViewById<TextView>(R.id.tvConferirEstado)
    private val progresso = vista.findViewById<View>(R.id.pbConferir)
    private val rolagem = vista.findViewById<View>(R.id.svConferirTrocas)
    private val linhas = vista.findViewById<LinearLayout>(R.id.llConferirTrocas)
    private val previa = PreviaFalaElenco(activity)
    private var tarefa: Job? = null
    private var texto: String? = null
    private val dialogo = AlertDialog.Builder(activity)
        .setTitle(R.string.conferir_trocas_titulo)
        .setView(vista)
        .setPositiveButton(R.string.conv_fechar, null)
        .create()

    fun mostrar() {
        dialogo.setOnDismissListener {
            tarefa?.cancel()
            previa.parar()
            activity.lifecycle.removeObserver(this)
        }
        activity.lifecycle.addObserver(this)
        activity.mostrarDialogo(dialogo)
        conferir()
    }

    override fun onStop(owner: LifecycleOwner) = previa.parar()

    private fun conferir() {
        if (!dialogo.isShowing) return
        tarefa?.cancel()
        val posicao = rolagem.scrollY
        linhas.removeAllViews()
        rolagem.visibility = View.GONE
        progresso.visibility = View.VISIBLE
        estado.setText(R.string.conferir_trocas_carregando)
        estado.visibility = View.VISIBLE
        tarefa = activity.lifecycleScope.launch {
            try {
                val agrupadas = withContext(Dispatchers.IO) { carregarTrocas() }
                if (agrupadas.isEmpty()) {
                    estado.setText(R.string.conferir_trocas_vazio)
                } else {
                    estado.visibility = View.GONE
                    agrupadas.forEach(::adicionarLinha)
                    rolagem.visibility = View.VISIBLE
                    rolagem.post { rolagem.scrollTo(0, posicao) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                estado.setText(R.string.conferir_trocas_erro)
            } finally {
                progresso.visibility = View.GONE
            }
        }
    }

    private suspend fun carregarTrocas(): List<TrocaAgrupada> {
        val livro = texto ?: run {
            val resultado = TextoNarravelDoLivro(activity).carregar(pedido.caminho)
            check(resultado is ExtractionResult.Success)
            resultado.texto.paragrafos.joinToString("\n") { it.texto }.also { texto = it }
        }
        val dicionario = PronunciationDialog.dicionarioEfetivo(activity, pedido.caminho)
        val trocas = PythonEngineUseCase(activity).relatorioDeTrocas(livro, pedido.voz, dicionario)
        return AgrupadorDeTrocas.agrupar(trocas, LIMITE_TROCAS)
    }

    private fun adicionarLinha(troca: TrocaAgrupada) {
        val linha = inflater.inflate(android.R.layout.simple_list_item_1, linhas, false) as TextView
        linha.text = formatarLinhaTroca(troca)
        linha.isFocusable = true
        linha.setOnClickListener { revisar(troca) }
        linhas.addView(linha)
    }

    private fun revisar(troca: TrocaAgrupada) {
        val exemplo = requireNotNull(troca.exemplo)
        val frase = fraseDaPronuncia(exemplo.paragrafo, troca.antes, exemplo.inicio) ?: troca.antes
        var botao: TextView? = null
        val fluxo = OuvirNoFluxo(
            tocar = { fala ->
                previa.alternarPronuncia(pedido, fala) { ativa ->
                    botao?.setText(if (ativa) R.string.previa_inicio_parar else R.string.pron_listen_sentence)
                }
            },
            aoMostrar = { editor ->
                botao = editor.getButton(AlertDialog.BUTTON_NEUTRAL)
                botao?.setText(R.string.pron_listen_sentence)
                editor.setOnDismissListener { previa.parar() }
            },
            frase = frase,
            revisao = true
        )
        PronunciationDialog.show(activity, troca.antes, pedido.caminho, onOuvir = fluxo, onConcluido = ::conferir)
    }

    private companion object {
        const val LIMITE_TROCAS = 300
    }
}
