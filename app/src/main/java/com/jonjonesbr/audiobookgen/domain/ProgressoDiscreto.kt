package com.jonjonesbr.audiobookgen.domain

/** O que fazer com o percentual discreto da margem de baixo do Leitor. */
enum class ProgressoDiscreto {
    /** À vista, com a faixa dele. */
    MOSTRAR,

    /** Escondido, sem mexer na faixa: há uma seleção aberta, e o texto não pode mudar de lugar. */
    SEGURAR,

    /** Escondido e sem faixa. */
    TIRAR,
}

/** O que está à vista no Leitor agora. */
data class SituacaoDoProgresso(
    val temPercentual: Boolean,
    val cabecalhoVisivel: Boolean,
    val painelDaGuiadaVisivel: Boolean,
    val miniPlayerVisivel: Boolean,
    val selecaoAberta: Boolean,
)

/**
 * Regra do percentual discreto: só na leitura silenciosa com as barras ocultas. A barra do capítulo (no cabeçalho) e o
 * painel da guiada já mostram o progresso, e com o mini player há áudio tocando. Sem Android.
 */
fun progressoDiscreto(s: SituacaoDoProgresso): ProgressoDiscreto = when {
    s.selecaoAberta -> ProgressoDiscreto.SEGURAR
    !s.temPercentual || s.cabecalhoVisivel -> ProgressoDiscreto.TIRAR
    s.painelDaGuiadaVisivel || s.miniPlayerVisivel -> ProgressoDiscreto.TIRAR
    else -> ProgressoDiscreto.MOSTRAR
}

/**
 * Margem de baixo da lista, em px. No modo páginas é sempre 0: o percentual cabe no respiro que a página já deixa,
 * e a paginação não muda. No vertical o texto rola até a borda, então a lista termina acima da [faixa].
 */
fun margemDoProgressoDiscreto(
    estado: ProgressoDiscreto,
    paginas: Boolean,
    atual: Int,
    faixa: Int,
): Int = when {
    paginas -> 0
    estado == ProgressoDiscreto.MOSTRAR -> faixa
    estado == ProgressoDiscreto.SEGURAR -> atual
    else -> 0
}
