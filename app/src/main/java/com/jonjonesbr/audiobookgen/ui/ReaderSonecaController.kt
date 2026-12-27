package com.jonjonesbr.audiobookgen.ui

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.service.SleepTimerManager
import com.jonjonesbr.audiobookgen.util.textosDaSoneca
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Sleep timer do leitor (diálogo + observação da contagem) — extraído de [ReaderRetornoController]
 * pra reduzir o número de funções do arquivo (T2.2). Padrão do projeto: activity + callbacks no
 * construtor, sem acessar campos da Activity.
 */
class ReaderSonecaController(
    private val activity: AppCompatActivity,
    private val callbacks: Callbacks,
) {
    private val dialogos = DialogosAbertos(activity)
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)
    // Pergunta "Manter a soneca para este livro?" aberta, se houver (ver atualizarPerguntaDeTroca).
    private var dialogoTroca: AlertDialog? = null

    data class Callbacks(
        val obterManager: () -> GuidedPlayerManager?,
        val paragrafoVisivel: () -> Int?,
        val tocarDesde: (Int) -> Unit,
        val pausarGuided: () -> Unit,
        val pausarPlayerSeTocando: () -> Unit,
        val onAtualizarSoneca: (rotulo: String, descricao: String) -> Unit,
    )

    fun mostrarDialogoSleepTimer() {
        // Passa o token da sessão de leitura guiada vigente nesta Activity: se o timer
        // expirar, só ela (não uma sessão futura/diferente) deve ser pausada.
        val manager = callbacks.obterManager()
        val caminho = manager?.caminhoArquivo
        SleepTimerDialog.show(activity, manager?.sessionToken, aoArmar = {
            manager?.guardarInicioSoneca(callbacks.paragrafoVisivel())
        }) {
            val indice = manager?.inicioSoneca() ?: return@show null
            RetornoSoneca(activity.getString(R.string.notif_paragrafo, indice + 1)) {
                if (callbacks.obterManager() === manager && manager.caminhoArquivo == caminho &&
                    manager.inicioSoneca() == indice
                ) callbacks.tocarDesde(indice)
            }
        }
    }

    fun observarSleepTimer() {
        val stm = SleepTimerManager
        activity.lifecycleScope.launch {
            activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                stm.finished.collect {
                    callbacks.pausarPlayerSeTocando()
                    // Só pausa a leitura guiada se a soneca foi ligada para ESTA sessão (token
                    // vigente no momento do start()) — evita pausar uma sessão diferente da
                    // que estava tocando quando a soneca foi ligada (ex.: soneca ligada para o
                    // player de áudio convertido, ou para uma leitura guiada já substituída).
                    val token = callbacks.obterManager()?.sessionToken
                    if (token != null && stm.armedToken == token) {
                        callbacks.pausarGuided()
                    }
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_leitura_pausada_soneca),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        // Mostra o tempo restante da soneca na tela (chip no player guiado), ou "fim do cap." no modo capítulo.
        activity.lifecycleScope.launch {
            activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(stm.remainingMs, stm.fimDoCapitulo) { ms, cap -> activity.textosDaSoneca(ms, cap) }
                    .collect { textos ->
                        // Chip sempre visível: 😴 sem soneca (toque para definir); contagem ou fim do cap. se ativa.
                        callbacks.onAtualizarSoneca(textos.rotulo, textos.descricao)
                    }
            }
        }
        // Sessão nova que começou a tocar com a soneca ativa (outro livro): pergunta se mantém.
        activity.lifecycleScope.launch {
            activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                stm.confirmacaoTrocaPendente.collect { atualizarPerguntaDeTroca(it) }
            }
        }
    }

    /**
     * Mostra (ou fecha) a pergunta de manter a soneca para a sessão [tokenPendente]. Fechar sem escolher (voltar,
     * toque fora) mantém a soneca, como o botão Manter. A contagem já está re-atrelada à sessão quando a pergunta
     * sai, então não há janela em que ela "não funciona". É foto do momento: ao girar a tela, a pendência
     * continua e a nova Activity refaz a pergunta.
     */
    private fun atualizarPerguntaDeTroca(tokenPendente: Long?) {
        val stm = SleepTimerManager
        if (tokenPendente == null || tokenPendente != callbacks.obterManager()?.sessionToken || !stm.isActive) {
            dialogoTroca?.dismiss()
            dialogoTroca = null
            return
        }
        // Já aberta (ex.: voltou do segundo plano sem recriar a tela): não empilha outra.
        if (dialogoTroca?.isShowing == true) return
        val restante = stm.remainingMs.value
        val mensagem = if (restante != null && !stm.fimDoCapitulo.value) {
            activity.getString(R.string.sleep_timer_troca_restante, stm.formatRemaining(restante))
        } else {
            activity.getString(R.string.sleep_timer_troca_fim_capitulo)
        }
        dialogoTroca = AlertDialog.Builder(activity)
            .setTitle(R.string.sleep_timer_troca_titulo)
            .setMessage(mensagem)
            .setPositiveButton(R.string.sleep_timer_manter) { _, _ -> stm.confirmarSessaoNova() }
            .setNegativeButton(R.string.sleep_timer_cancelar_soneca) { _, _ ->
                stm.cancel()
                Toast.makeText(activity, R.string.toast_sleep_timer_off, Toast.LENGTH_SHORT).show()
            }
            // Voltar ou toque fora conta como Manter. Não é setOnDismissListener: ele também roda ao fechar pelos
            // botões e no onDestroy da rotação, e aí confirmaria por engano.
            .setOnCancelListener { stm.confirmarSessaoNova() }
            .exibir()
    }
}
