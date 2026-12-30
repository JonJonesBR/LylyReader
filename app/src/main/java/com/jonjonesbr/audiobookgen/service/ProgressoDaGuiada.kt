package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.os.PowerManager
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.ContadorDeEscuta
import com.jonjonesbr.audiobookgen.player.AudioPlayerEngine
import com.jonjonesbr.audiobookgen.util.VisibilidadeDoApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Progresso da leitura guiada: o tique que lê o player enquanto ele toca (barra, palavra atual e minutos de escuta).
 * Saiu do [GuidedPlayerManager]; o estado é publicado por [Callbacks.atualizarEstado].
 */
internal class ProgressoDaGuiada(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val appPrefs: AppPrefs,
    private val sequencia: SequenciaDeTrechos,
    private val callbacks: Callbacks
) {
    /** Motor atual (null sem motor) e a publicação de uma mudança no estado da leitura. */
    class Callbacks(
        val motorAtual: () -> AudioPlayerEngine?,
        val atualizarEstado: ((GuidedState) -> GuidedState) -> Unit
    )

    private var progressJob: Job? = null

    private val contadorDeEscuta = ContadorDeEscuta { appPrefs.registroDeEstatisticas }

    /** Liga o tique de progresso (cancela o anterior). */
    fun iniciar() {
        progressJob?.cancel()
        val ritmo = RitmoDoProgresso {
            telaAcesa() && (!VisibilidadeDoApp.monitorado || VisibilidadeDoApp.appVisivel)
        }
        progressJob = coroutineScope.launch {
            // Intervalo que acabou de ser esperado: é o que o tick credita nas estatísticas. O 1º credita meio
            // intervalo, que compensa em média a parte final perdida quando o trecho acaba entre dois ticks.
            var esperado = ritmo.proximo() / 2
            while (isActive) {
                if (callbacks.motorAtual()?.isPlaying() == true) {
                    atualizar()
                    registrarTickDeEscuta(esperado)
                }
                esperado = ritmo.proximo()
                delay(esperado)
            }
        }
    }

    /** Desliga o tique e limpa a barra e a palavra atual. */
    fun parar() {
        progressJob?.cancel()
        progressJob = null
        callbacks.atualizarEstado { it.copy(progressPct = 0f, palavraAtual = null) }
    }

    /** Lê posição e duração do player e publica o progresso e a palavra do instante. */
    fun atualizar() {
        val engine = callbacks.motorAtual() ?: return
        val pos = engine.getCurrentPosition()
        val dur = engine.getDuration()
        if (dur <= 0) return
        val pctBruto = pos.toFloat() / dur.toFloat()
        // No modo oração, o arquivo tocando é só um TRECHO do parágrafo:
        // mapeia o progresso do áudio para a posição de TEXTO dentro do
        // parágrafo inteiro (oracaoCharsInicio/oracaoChars), pro destaque/
        // scroll da leitura guiada acompanharem sem "pular" entre trechos.
        val pctFinal = sequencia.progressoNoLivro(sequencia.percentualDoParagrafo(pctBruto))
        val palavraNoLivro = sequencia.palavraNoLivro(pos)
        callbacks.atualizarEstado {
            if (it.progressPct == pctFinal && it.palavraAtual == palavraNoLivro) it
            else it.copy(progressPct = pctFinal, palavraAtual = palavraNoLivro)
        }
    }

    /** Zera a contagem de escuta (o livro mudou: os minutos do anterior não valem para o novo). */
    fun zerarContadorDeEscuta() {
        contadorDeEscuta.zerar()
    }

    /** Tela acesa segundo o sistema. Sem como perguntar, conta como acesa: o pior caso é o polling de 50 ms. */
    private fun telaAcesa(): Boolean =
        runCatching { (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive }
            .getOrNull() ?: true

    /** Acumula o tempo [ms] realmente tocando e credita minutos inteiros nas estatísticas. */
    private fun registrarTickDeEscuta(ms: Long) {
        val minutos = contadorDeEscuta.somar(ms)
        if (minutos > 0) StatsStore.registrarMinutosOuvidos(context, minutos)
    }
}
