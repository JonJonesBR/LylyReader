package com.jonjonesbr.audiobookgen.service

internal data class PosicaoDaNarracao(
    val indice: Int,
    val capitulo: Int?,
    val geracao: Int,
    val comandos: Long
) {
    fun continua(anterior: PosicaoDaNarracao): Boolean =
        indice > 0 && indice - 1 == anterior.indice &&
            geracao == anterior.geracao + 1 && comandos == anterior.comandos + 1
}

internal enum class TipoDeTransicao(val id: String) {
    PRIMEIRO_PLAY("primeira"),
    SALTO_CAPITULO("salto_capitulo"),
    PARAGRAFO("paragrafo"),
    CAPITULO("capitulo"),
    DESCONHECIDA("desconhecida")
}

internal data class MedidaDeTransicao(
    val tipo: TipoDeTransicao,
    val intervaloMs: Long,
    val pausaMs: Int?,
    val excessoMs: Long?
)

private data class FimDaNarracao(
    val posicao: PosicaoDaNarracao,
    val fimNs: Long,
    val pausaMs: Int?
) {
    fun medir(atual: PosicaoDaNarracao, inicioNs: Long): MedidaDeTransicao? {
        // Os dois contadores avançam uma vez no play() automático que prepara o parágrafo seguinte.
        val intervalo = IntervaloDeNarracao(fimNs, posicao.comandos + 1, pausaMs ?: 0)
        val intervaloMs = intervalo.medirMs(inicioNs, atual.comandos) ?: return null
        return MedidaDeTransicao(
            tipoDaFronteira(posicao.capitulo, atual.capitulo),
            intervaloMs,
            pausaMs,
            pausaMs?.let { intervalo.excessoMs(intervaloMs) }
        )
    }
}

private fun tipoDaFronteira(anterior: Int?, atual: Int?): TipoDeTransicao = when {
    anterior == null || anterior < 0 || atual == null || atual < 0 -> TipoDeTransicao.DESCONHECIDA
    anterior != atual -> TipoDeTransicao.CAPITULO
    else -> TipoDeTransicao.PARAGRAFO
}

private data class PedidoDeTransicao(
    val posicao: PosicaoDaNarracao,
    val pedidoNs: Long,
    val tipoInicial: TipoDeTransicao?,
    val fimAnterior: FimDaNarracao?
) {
    fun medir(inicioNs: Long): MedidaDeTransicao? {
        val tipo = tipoInicial ?: return fimAnterior?.medir(posicao, inicioNs)
        val intervalo = IntervaloDeNarracao(pedidoNs, posicao.comandos, 0)
        return intervalo.medirMs(inicioNs, posicao.comandos)?.let {
            MedidaDeTransicao(tipo, it, pausaMs = null, excessoMs = null)
        }
    }
}

/** Estado do diagnóstico de um livro no player, do pedido de play ao fim anterior à pausa. */
internal class TransicoesDaNarracao(private val agoraNs: () -> Long = System::nanoTime) {
    private var pedido: PedidoDeTransicao? = null
    private var tocando: PosicaoDaNarracao? = null
    private var fimAnterior: FimDaNarracao? = null
    private var jaTocouNoLivro = false

    fun preparar(atual: PosicaoDaNarracao, automatico: Boolean, saltoDeCapitulo: Boolean) {
        val tipoInicial = when {
            saltoDeCapitulo -> TipoDeTransicao.SALTO_CAPITULO
            !jaTocouNoLivro -> TipoDeTransicao.PRIMEIRO_PLAY
            else -> null
        }
        val fim = fimAnterior?.takeIf { automatico && atual.continua(it.posicao) }
        pedido = PedidoDeTransicao(atual, agoraNs(), tipoInicial, fim)
        tocando = null
        fimAnterior = null
    }

    fun iniciar(posicao: PosicaoDaNarracao, inicioNs: Long = agoraNs()): MedidaDeTransicao? {
        jaTocouNoLivro = true
        val atual = pedido ?: return null
        pedido = null
        if (atual.posicao != posicao) return null
        tocando = posicao
        return atual.medir(inicioNs)
    }

    fun terminar(atual: PosicaoDaNarracao, fimNs: Long, pausaMs: Int?) {
        if (tocando != atual) return
        fimAnterior = FimDaNarracao(atual, fimNs, pausaMs)
        tocando = null
    }

    fun invalidar() {
        pedido = null
        tocando = null
        fimAnterior = null
    }

    fun reiniciar() {
        invalidar()
        jaTocouNoLivro = false
    }
}
