package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.DecisaoDownloadSilencioso
import com.jonjonesbr.audiobookgen.domain.EstadoDownload
import com.jonjonesbr.audiobookgen.domain.PoliticaDownloadSilencioso
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Aplica a [PoliticaDownloadSilencioso] ao pacote recomendado: lê disco e rede fora da main thread, enfileira
 * como automático na [DownloadCentral] (na main, como antes) e grava o estado em [AppPrefs]. Usado pela
 * EscolhaPrimeiroLivro e pela MeusLivrosActivity (tentativa seguinte, quando ficou pendente).
 *
 * "Iniciado" e "pendente" só mudam por decisão: o app marca iniciado quando o pacote fica pronto, e a pessoa
 * marca quando pausa, cancela ou apaga (ver [pessoaDecidiu]). Enfileirar como automático não muda nada.
 */
object DownloadSilenciosoDaVoz {

    private const val BYTES_POR_MB = 1024L * 1024L

    /** Resultado da avaliação de disco e rede; [recomendadoPronto]: o pacote recomendado já está pronto. */
    private class Avaliacao(val decisao: DecisaoDownloadSilencioso, val recomendadoPronto: Boolean)

    /**
     * [primeiraAbertura]: true na EscolhaPrimeiroLivro. A pendência é marcada antes de avaliar, para a
     * tentativa não se perder se a tela fechar no meio; só o pacote pronto ou a decisão da pessoa a desmarca.
     */
    suspend fun tentar(context: Context, primeiraAbertura: Boolean): DecisaoDownloadSilencioso {
        val app = context.applicationContext
        val prefs = AppPrefs(app)
        if (primeiraAbertura && !prefs.downloadOfflineSilenciosoIniciado) prefs.downloadOfflineSilenciosoPendente = true
        val avaliacao = withContext(Dispatchers.IO) { avaliar(app) }
        // Relido depois da avaliação: outra tela pode ter decidido enquanto isso.
        val decisao = if (prefs.downloadOfflineSilenciosoIniciado) {
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE
        } else {
            avaliacao.decisao
        }
        when (decisao) {
            // Não mexe em iniciado/pendente: a pendência segue até o pacote ficar pronto (ou a pessoa decidir).
            DecisaoDownloadSilencioso.INICIAR ->
                DownloadCentral.enfileirarAutomatico(app, PoliticaDownloadSilencioso.PACOTE_RECOMENDADO)
            DecisaoDownloadSilencioso.DEIXAR_PENDENTE -> Unit // a pendência já está marcada
            DecisaoDownloadSilencioso.LIMPAR_PENDENTE -> {
                if (avaliacao.recomendadoPronto) marcarConcluido(app)
                prefs.downloadOfflineSilenciosoPendente = false
            }
        }
        return decisao
    }

    /** O pacote recomendado ficou pronto: não é para baixar de novo sozinho, e não há mais pendência. */
    fun marcarConcluido(context: Context) {
        val prefs = AppPrefs(context.applicationContext)
        prefs.downloadOfflineSilenciosoIniciado = true
        prefs.downloadOfflineSilenciosoPendente = false
    }

    /**
     * Pedido da pessoa (baixar, pausar, cancelar ou apagar) sobre estes ids. Se o recomendado está entre eles,
     * a decisão está tomada: não baixa de novo sozinho e a pendência é limpa.
     */
    fun pessoaDecidiu(context: Context, ids: Collection<String>) {
        if (PoliticaDownloadSilencioso.PACOTE_RECOMENDADO !in ids) return
        val prefs = AppPrefs(context.applicationContext)
        prefs.downloadOfflineSilenciosoIniciado = true
        prefs.downloadOfflineSilenciosoPendente = false
    }

    /** Disco e rede: chamar fora da main thread. Sem o pacote recomendado no catálogo, não há o que baixar. */
    private fun avaliar(app: Context): Avaliacao {
        val pacotes = VoiceCatalog.pacotesRegistrados()
        val recomendado = pacotes.firstOrNull { it.id == PoliticaDownloadSilencioso.PACOTE_RECOMENDADO }
            ?: return Avaliacao(DecisaoDownloadSilencioso.LIMPAR_PENDENTE, recomendadoPronto = false)
        val recomendadoPronto = recomendado.download != null && recomendado.isPronto(app)
        val temVozPronta = recomendadoPronto || pacotes.any { it.download != null && it.isPronto(app) }
        val estados = DownloadCentral.andamento.value.mapValues { it.value.estado }
        val decisao = PoliticaDownloadSilencioso.decidir(
            temVozPronta = temVozPronta,
            vozNaFilaOuFalhou = PoliticaDownloadSilencioso.temVozNaFila(estados, pacotes.map { it.id }.toSet()) ||
                estados[PoliticaDownloadSilencioso.PACOTE_RECOMENDADO] == EstadoDownload.ERRO,
            redeTarifada = NetworkStatus.isMetered(app) || !NetworkStatus.isOnline(app),
            espacoLivreBytes = app.filesDir.usableSpace,
            tamanhoBytes = recomendado.tamanhoDownloadMb.toLong() * BYTES_POR_MB
        )
        return Avaliacao(decisao, recomendadoPronto)
    }
}
