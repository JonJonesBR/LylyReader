package com.jonjonesbr.audiobookgen.domain

/** Arquivo da importação em lote que não entrou na biblioteca, com o nome e o motivo já traduzidos. */
data class FalhaDeImportacaoEmLote(val nome: String, val motivo: String)

/** Linhas "nome — motivo" para o diálogo e quantas falhas ficaram de fora da lista. */
data class ResumoDeFalhasDeImportacao(val linhas: List<String>, val restantes: Int)

private const val LIMITE_DE_FALHAS_MOSTRADAS = 10

/**
 * Monta o texto da lista de falhas: no máximo [limite] linhas "nome — motivo"; o resto vira só a contagem.
 * Regra pura, sem Context: quem mostra o "+N" é a tela, com o texto do idioma.
 */
fun resumirFalhasDeImportacao(
    falhas: List<FalhaDeImportacaoEmLote>,
    limite: Int = LIMITE_DE_FALHAS_MOSTRADAS,
): ResumoDeFalhasDeImportacao {
    val mostradas = falhas.take(limite.coerceAtLeast(0))
    val linhas = mostradas.map { "${it.nome} — ${it.motivo}" }
    return ResumoDeFalhasDeImportacao(linhas, restantes = falhas.size - mostradas.size)
}
