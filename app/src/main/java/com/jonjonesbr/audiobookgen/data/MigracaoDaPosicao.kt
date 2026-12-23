package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.reescalarPosicaoLeitura

/**
 * Migração de um PDF já aberto quando a divisão em parágrafos mudou (outra versão do app extrai mais ou menos
 * parágrafos). Posição de leitura, marcadores e destaques são reescalados pela mesma proporção. Chamada antes de
 * o texto chegar à tela e também pela fila "Ler tudo", para os dois caminhos usarem a mesma regra.
 */
object MigracaoDaPosicao {

    fun migrarSePdf(context: Context, caminho: String, totalAtual: Int) {
        if (!caminho.endsWith(".pdf", ignoreCase = true) || totalAtual <= 0) return
        val prefs = AppPrefs(context)
        val totalSalvo = prefs.totalParagrafosLeitura(caminho)
        if (totalSalvo <= 0 || totalSalvo == totalAtual) return
        // Marcadores e destaques primeiro: se algo falhar, o total salvo continua antigo e a migração roda de novo.
        BookmarkStore.reindexarParagrafos(context, caminho, totalSalvo, totalAtual)
        HighlightStore.reindexarParagrafos(context, caminho, totalSalvo, totalAtual)
        val posicao = prefs.posicaoLeitura(caminho, -1)
        prefs.salvarPosicaoLeitura(caminho, reescalarPosicaoLeitura(posicao, totalSalvo, totalAtual), totalAtual)
    }
}
