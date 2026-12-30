package com.jonjonesbr.audiobookgen.domain

/**
 * O que fazer com o download offline silencioso do primeiro acesso (pacote recomendado):
 * - [INICIAR]: enfileirar agora (fora de rede tarifada, com internet e espaço de sobra);
 * - [DEIXAR_PENDENTE]: não dá para agora; tenta de novo numa próxima abertura (ver MeusLivrosActivity);
 * - [LIMPAR_PENDENTE]: não precisa mais (já há voz baixada, ou download em andamento/na fila).
 */
enum class DecisaoDownloadSilencioso { INICIAR, DEIXAR_PENDENTE, LIMPAR_PENDENTE }

/**
 * Download offline silencioso do primeiro acesso ("Escolha seu livro") e das tentativas seguintes: baixa o
 * pacote recomendado em segundo plano, uma vez só. Usa a mesma regra de [espacoSuficiente] da Central.
 */
object PoliticaDownloadSilencioso {

    /** Pacote do catálogo baixado sem pedir: Phonon 40M (`VoiceCatalog`, id "phonon-40m"). */
    const val PACOTE_RECOMENDADO = "phonon-40m"

    /** Algum dos [idsDeVoz] está na fila ou baixando? Os livros usam a mesma fila e não contam. */
    fun temVozNaFila(estados: Map<String, EstadoDownload>, idsDeVoz: Set<String>): Boolean =
        idsDeVoz.any { estados[it] == EstadoDownload.NA_FILA || estados[it] == EstadoDownload.BAIXANDO }

    /**
     * [temVozOuFila]: já há algum pacote de voz pronto ou um download em andamento/na fila (não precisa baixar).
     * [redeTarifada] deve ser true também quando não há internet (o download não teria como começar).
     */
    fun decidir(
        temVozOuFila: Boolean,
        redeTarifada: Boolean,
        espacoLivreBytes: Long,
        tamanhoBytes: Long
    ): DecisaoDownloadSilencioso = when {
        temVozOuFila -> DecisaoDownloadSilencioso.LIMPAR_PENDENTE
        !redeTarifada && espacoSuficiente(espacoLivreBytes, tamanhoBytes) -> DecisaoDownloadSilencioso.INICIAR
        else -> DecisaoDownloadSilencioso.DEIXAR_PENDENTE
    }
}
