package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import com.jonjonesbr.audiobookgen.domain.InicioGuiadoExplicito
import com.jonjonesbr.audiobookgen.domain.ReadingStartDetector
import com.jonjonesbr.audiobookgen.domain.TextoExtraido

internal const val EXTRA_INICIO_EXPLICITO = "extra_inicio_explicito"

/** Parágrafo em que a narração começa. O pedido fica na intent até a leitura começar (GuidedReadingBarController). */
internal fun Intent.inicioDaNarracao(texto: TextoExtraido, posicaoSalva: () -> Int): Int {
    val total = texto.paragrafos.size
    val pedido = InicioGuiadoExplicito.indice(getIntExtra(EXTRA_INICIO_EXPLICITO, -1), total)
    if (pedido != null) return pedido
    val salvo = posicaoSalva()
    // Na fila, livros lidos até o fim recomeçam.
    return if (hasExtra(ReaderActivity.EXTRA_FILA_SEQUENCIA)) {
        ReadingStartDetector.indiceParaFilaSequencia(salvo, total, texto.capitulos)
    } else {
        ReadingStartDetector.indiceParaContinuar(salvo, total, texto.capitulos)
    }
}
