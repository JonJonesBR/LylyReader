package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.DecisaoDownloadSilencioso
import com.jonjonesbr.audiobookgen.domain.PoliticaDownloadSilencioso
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Aplica a [PoliticaDownloadSilencioso] ao pacote recomendado: lê disco e rede fora da main thread, enfileira
 * na [DownloadCentral] (na main, como antes) e grava o estado em [AppPrefs]. Usado pela EscolhaPrimeiroLivro
 * e pela MeusLivrosActivity (tentativa seguinte, quando ficou pendente).
 */
object DownloadSilenciosoDaVoz {

    private const val BYTES_POR_MB = 1024L * 1024L

    /**
     * [primeiraAbertura]: true na EscolhaPrimeiroLivro. A pendência é marcada antes de avaliar, para a tentativa
     * não se perder se a tela fechar no meio; iniciar ou não precisar mais a desmarca.
     */
    suspend fun tentar(context: Context, primeiraAbertura: Boolean): DecisaoDownloadSilencioso {
        val app = context.applicationContext
        val prefs = AppPrefs(app)
        if (primeiraAbertura && !prefs.downloadOfflineSilenciosoIniciado) prefs.downloadOfflineSilenciosoPendente = true
        val avaliada = withContext(Dispatchers.IO) { avaliar(app) }
        // Relido depois da avaliação: outra tela pode ter enfileirado o pacote enquanto isso.
        val decisao =
            if (prefs.downloadOfflineSilenciosoIniciado) DecisaoDownloadSilencioso.LIMPAR_PENDENTE else avaliada
        when (decisao) {
            DecisaoDownloadSilencioso.INICIAR -> {
                DownloadCentral.enfileirar(app, listOf(PoliticaDownloadSilencioso.PACOTE_RECOMENDADO))
                prefs.downloadOfflineSilenciosoIniciado = true
                prefs.downloadOfflineSilenciosoPendente = false
            }
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE -> Unit // a pendência já está marcada
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE ->
                prefs.downloadOfflineSilenciosoPendente = false
        }
        return decisao
    }

    /** Disco e rede: chamar fora da main thread. Sem o pacote recomendado no catálogo, não há o que baixar. */
    private fun avaliar(app: Context): DecisaoDownloadSilencioso {
        val pacotes = VoiceCatalog.pacotesRegistrados()
        val recomendado = pacotes.firstOrNull { it.id == PoliticaDownloadSilencioso.PACOTE_RECOMENDADO }
            ?: return DecisaoDownloadSilencioso.LIMPAR_PENDENTE
        val temVoz = pacotes.any { it.download != null && it.isPronto(app) }
        val estados = DownloadCentral.andamento.value.mapValues { it.value.estado }
        val vozNaFila = PoliticaDownloadSilencioso.temVozNaFila(estados, pacotes.map { it.id }.toSet())
        return PoliticaDownloadSilencioso.decidir(
            temVozOuFila = temVoz || vozNaFila,
            redeTarifada = NetworkStatus.isMetered(app) || !NetworkStatus.isOnline(app),
            espacoLivreBytes = app.filesDir.usableSpace,
            tamanhoBytes = recomendado.tamanhoDownloadMb.toLong() * BYTES_POR_MB
        )
    }
}
