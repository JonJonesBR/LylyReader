package com.jonjonesbr.audiobookgen.domain

/** Uma troca feita pela normalização: como o texto está (`antes`) e como será falado (`depois`). */
data class TrocaNormalizador(val antes: String, val depois: String, val exemplo: ExemploTroca? = null)

/** O Python conta caracteres Unicode. A posição usada pelo editor é em unidades UTF-16. */
data class ExemploTroca(val paragrafo: String, val posicaoUnicode: Int) {
    val inicio: Int get() = paragrafo.offsetByCodePoints(0, posicaoUnicode)
}

/** Trocas iguais reunidas: quantas vezes o mesmo par `antes → depois` aparece no texto. */
data class TrocaAgrupada(
    val antes: String,
    val depois: String,
    val contagem: Int,
    val exemplo: ExemploTroca? = null
)

/** Agrupa o relatório de trocas para exibir sem repetição (função pura). */
object AgrupadorDeTrocas {

    /**
     * Deduplica pares iguais, conta as ocorrências, ordena por contagem (maior primeiro) e depois
     * alfabeticamente pelo `antes` e pelo `depois`, e corta no `limite`. Limite menor ou igual a zero
     * devolve lista vazia.
     */
    fun agrupar(trocas: List<TrocaNormalizador>, limite: Int): List<TrocaAgrupada> {
        if (limite <= 0) return emptyList()
        return trocas
            .groupingBy { it.antes to it.depois }
            .fold({ _, troca -> TrocaAgrupada(troca.antes, troca.depois, 0, troca.exemplo) }) { _, grupo, _ ->
                grupo.copy(contagem = grupo.contagem + 1)
            }
            .values
            .sortedWith(
                Comparator { a, b ->
                    when {
                        a.contagem != b.contagem -> b.contagem.compareTo(a.contagem)
                        a.antes != b.antes -> a.antes.compareTo(b.antes, ignoreCase = true)
                        else -> a.depois.compareTo(b.depois, ignoreCase = true)
                    }
                }
            )
            .take(limite)
    }
}

/** Linha da lista de conferência: "antes → depois (×N)" (função pura). */
fun formatarLinhaTroca(troca: TrocaAgrupada): String =
    "${troca.antes} → ${troca.depois} (×${troca.contagem})"
