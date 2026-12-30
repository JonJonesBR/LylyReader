package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import kotlinx.coroutines.delay

/**
 * Avanço da leitura guiada: o próximo parágrafo, o fim de cada parágrafo (com a pausa natural e a soneca de fim de
 * capítulo) e o fim do livro. Saiu do [GuidedPlayerManager]; a ordem dos efeitos é a mesma de antes.
 */
internal class AvancoDaGuiada(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val diagnostico: DiagnosticoDaGuiada,
    private val soneca: SonecaNaGuiada,
    private val callbacks: Callbacks
) {
    private companion object {
        // Mesma tag do GuidedPlayerManager de antes: os logs deste caminho continuam saindo sob ela.
        const val TAG = "GuidedPlayerManager"
    }

    /** Estado do GuidedPlayerManager e as ações de leitura e de fila que o avanço usa. */
    @Suppress("LongParameterList")
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val indiceAtual: () -> Int,
        val velocidadeBase: () -> Float,
        val multiplicadorVelocidade: () -> Float,
        val aguardarRetomada: suspend () -> Unit,
        val lancarEspera: (bloco: suspend () -> Unit) -> Unit,
        val trocandoDeLivro: () -> Boolean,
        val haProximoDaFila: () -> Boolean,
        val iniciarParagrafo: (indice: Int, automatico: Boolean) -> Unit,
        val iniciarTrocaDeLivro: () -> Unit,
        val pararComoConcluido: () -> Unit,
        val caminhoArquivo: () -> String
    )

    /** Toca o próximo parágrafo (o gesto "próximo" da tela ou da notificação). */
    fun next() {
        avancarParagrafo(automatico = false)
    }

    /** Avança sozinho, depois do fim de um parágrafo ou de uma soneca de capítulo liberada. */
    fun avancarAutomatico() {
        avancarParagrafo(automatico = true)
    }

    private fun avancarParagrafo(automatico: Boolean) {
        // Sem leitura em curso (-1): "próximo" não tem de onde avançar; antes tocava o 1º parágrafo.
        val currentIndex = callbacks.indiceAtual()
        if (currentIndex < 0) return
        // Livro seguinte da fila ainda carregando: o "próximo" da notificação não faz nada.
        if (callbacks.trocandoDeLivro()) return
        if (currentIndex < callbacks.paragrafos().size - 1) {
            callbacks.iniciarParagrafo(currentIndex + 1, automatico)
        } else {
            registrarFimDoLivro()
            if (callbacks.haProximoDaFila()) callbacks.iniciarTrocaDeLivro() else callbacks.pararComoConcluido()
        }
    }

    /** Fim de todo livro, com fila ou não: conta como concluído e grava o último parágrafo como posição final. */
    private fun registrarFimDoLivro() {
        val paragraphs = callbacks.paragrafos()
        val caminho = callbacks.caminhoArquivo()
        if (caminho.isBlank() || paragraphs.isEmpty()) return
        StatsStore.registrarLivroConcluido(context, caminho)
        appPrefs.salvarPosicaoLeitura(caminho, paragraphs.lastIndex, paragraphs.size)
    }

    /**
     * Pausa depois de um trecho (frase, oração ou fala). Sempre natural: varia com a pontuação, o tamanho da frase
     * e o fim do parágrafo (ver [PausasNaturais]), escalada pelo ritmo da narração ([EstiloDeRitmo.fator]). A troca
     * de estilo vale a partir da próxima pausa.
     */
    fun pausaDepoisDe(
        trecho: String,
        paragrafo: String,
        fimDoParagrafo: Boolean,
        speedVal: Float
    ): Int {
        val velocidade = speedVal * callbacks.multiplicadorVelocidade()
        val fator = appPrefs.estiloDeRitmo.fator
        return when {
            fimDoParagrafo -> pausaAposParagrafo(
                paragrafo, velocidade, fator, tipoEfetivoDe(callbacks.paragrafos().getOrNull(callbacks.indiceAtual()))
            )
            else -> pausaAposTrecho(trecho, velocidade, fator)
        }
    }

    /**
     * Fim do áudio de um parágrafo tocado inteiro (Edge, Android, nuvem): espera a pausa de fim de parágrafo,
     * escalada pelo ritmo, antes de avançar — antes o seguinte começava colado. A espera vira o
     * playJob: tocar outro parágrafo ou parar a cancela, e pausar a segura (ver aguardarRetomada).
     */
    fun aoTerminarParagrafoInteiro() {
        val indice = callbacks.indiceAtual()
        val paragrafo = callbacks.paragrafos().getOrNull(indice)
        val texto = paragrafo?.texto
        if (texto == null) {
            diagnostico.fimAntesDaPausa(null)
            onPlaybackCompleted()
            return
        }
        val pausaMs = pausaAposParagrafo(
            texto,
            callbacks.velocidadeBase() * callbacks.multiplicadorVelocidade(),
            appPrefs.estiloDeRitmo.fator,
            tipoEfetivoDe(paragrafo)
        )
        diagnostico.fimAntesDaPausa(pausaMs)
        callbacks.lancarEspera {
            delay(pausaMs.toLong())
            callbacks.aguardarRetomada()
            if (callbacks.indiceAtual() == indice) onPlaybackCompleted()
        }
    }

    /** Um parágrafo terminou de tocar: soneca de fim de capítulo ou o avanço automático. */
    fun onPlaybackCompleted() {
        diagnostico.paragrafoTerminou()
        Log.d(TAG, "Playback completed for paragraph ${callbacks.indiceAtual()}")
        if (soneca.segurarPeloCapitulo()) return
        avancarParagrafo(automatico = true)
    }
}
