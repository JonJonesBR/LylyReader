package com.jonjonesbr.audiobookgen.domain

internal data class PosicaoDoTrecho(val paragrafo: Int, val deslocamento: Int)

/** Apenas saltos explícitos. Digitar e percorrer resultados formam uma única consulta. */
internal class HistoricoDeTrechos {
    private val origens = ArrayDeque<PosicaoDoTrecho>()
    private var consultando = false
    val temAnterior get() = origens.isNotEmpty()

    fun guardar(origem: PosicaoDoTrecho, busca: Boolean) {
        if (busca && consultando) return
        consultando = busca
        if (origens.lastOrNull() != origem) {
            if (origens.size == LIMITE) origens.removeFirst()
            origens.addLast(origem)
        }
    }

    fun encerrarBusca() {
        consultando = false
    }

    fun voltar(): PosicaoDoTrecho? {
        encerrarBusca()
        return origens.removeLastOrNull()
    }

    private companion object {
        const val LIMITE = 20
    }
}
