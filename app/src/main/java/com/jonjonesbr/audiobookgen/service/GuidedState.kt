package com.jonjonesbr.audiobookgen.service

data class GuidedState(
    val index: Int,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val progressPct: Float = 0f,
    val error: String? = null,
    // True só quando index == -1 pelo LIVRO TER ACABADO: fim do último livro da fila, ou de um livro avulso
    // (último parágrafo concluído em next()). Distingue do usuário fechar a guiada manualmente (botão fechar,
    // sair da tela), que também zera pra -1 mas com livroConcluido = false.
    val livroConcluido: Boolean = false,
    /** Intervalo da palavra falada no parágrafo atual (Edge WordBoundary), ou null nos demais motores. */
    val palavraAtual: IntRange? = null
)
