package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.Paragrafo

/**
 * Soneca na leitura guiada: onde a soneca começou (para voltar ao mesmo parágrafo depois de limpar o texto) e a
 * pausa do fim de capítulo. Saiu do [GuidedPlayerManager]; ele entrega só lambdas ([Callbacks]).
 */
internal class SonecaNaGuiada(
    private val appPrefs: AppPrefs,
    private val sessionToken: Long,
    private val callbacks: Callbacks
) {
    /** Estado do GuidedPlayerManager e as ações de leitura que a soneca usa. */
    @Suppress("LongParameterList")
    class Callbacks(
        val caminhoArquivo: () -> String,
        val paragrafos: () -> List<Paragrafo>,
        val indiceAtual: () -> Int,
        val geracaoAtual: () -> Int,
        val pausar: () -> Unit,
        val aguardarRetomada: suspend () -> Unit,
        val avancar: () -> Unit,
        val lancarEspera: (bloco: suspend () -> Unit) -> Unit
    )

    fun guardarInicio(visivel: Int? = null) {
        val paragraphs = callbacks.paragrafos()
        val indice = callbacks.indiceAtual().takeIf { it in paragraphs.indices } ?: visivel ?: return
        val texto = paragraphs.getOrNull(indice)?.texto ?: return
        SleepTimerManager.registrarInicio(callbacks.caminhoArquivo(), guiada = true) {
            appPrefs.salvarInicioSonecaGuiada(
                callbacks.caminhoArquivo(), AppPrefs.InicioGuiada(indice, texto.hashCode())
            )
        }
    }

    fun inicio(): Int? {
        val caminho = callbacks.caminhoArquivo()
        val paragraphs = callbacks.paragrafos()
        val inicio = appPrefs.inicioSonecaGuiada(caminho)
        if (inicio == null || paragraphs.isEmpty()) return null
        // O texto pode ter sido limpo desde a ativação. Reencontra o parágrafo sem gravar seu conteúdo.
        val estimado = inicio.indice.coerceIn(paragraphs.indices)
        return maisPerto(TextosDosParagrafos(paragraphs), estimado) { it.hashCode() == inicio.hashTexto }
    }

    /**
     * Soneca "fim do capítulo": o parágrafo que acabou de tocar é o último do capítulo (ou do livro). Pausa aqui,
     * na fronteira, e só ao retomar passa ao parágrafo seguinte. Assim o áudio para com o último parágrafo inteiro
     * e a pausa final já feita. Pausar depois de avançar (pelo serviço, de forma assíncrona) deixaria o início do
     * capítulo seguinte tocando, principalmente com o áudio já em cache. Sem fade: não há corte a suavizar, e um
     * fade dentro do último trecho abafaria as últimas palavras. Devolve true se segurou a leitura.
     */
    fun segurarPeloCapitulo(): Boolean {
        val paragraphs = callbacks.paragrafos()
        val currentIndex = callbacks.indiceAtual()
        val atual = paragraphs.getOrNull(currentIndex)?.indiceCapitulo
        val seguinte = paragraphs.getOrNull(currentIndex + 1)?.indiceCapitulo
        val dispara = sonecaDeCapituloDispara(
            SleepTimerManager.fimDoCapitulo.value, SleepTimerManager.armedToken, sessionToken, atual, seguinte
        ) && SleepTimerManager.dispararFimDoCapitulo(sessionToken)
        if (!dispara) return false
        callbacks.pausar()
        // Guarda pela geração, não pelo índice: setParagraphs pode remapear currentIndex enquanto a leitura está
        // segurada (texto bruto → limpo), e um índice guardado deixaria o avanço preso para sempre.
        val geracao = callbacks.geracaoAtual()
        callbacks.lancarEspera {
            callbacks.aguardarRetomada()
            if (callbacks.geracaoAtual() == geracao) callbacks.avancar()
        }
        return true
    }
}
