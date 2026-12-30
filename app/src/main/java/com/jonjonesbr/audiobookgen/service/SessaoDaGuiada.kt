package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.util.CrashLogWriter

/**
 * Assume a sessão da leitura guiada quando um parágrafo começa a tocar: re-atrela uma soneca de outra sessão,
 * fecha o audiobook, para o manager anterior, publica a sessão na bridge e pede o serviço de primeiro plano.
 * Saiu do [GuidedPlayerManager]; a ordem dos passos é a mesma de antes.
 */
internal class SessaoDaGuiada(
    private val context: Context,
    private val sessionToken: Long,
    private val callbacks: Callbacks
) {
    /** Estado da bridge e do manager que a sessão consulta ou altera. */
    class Callbacks(
        val sessaoNova: () -> Boolean,
        val liberarManagerAnterior: () -> Unit,
        val ativarNaBridge: () -> Unit
    )

    fun assumir() {
        // Soneca ativa de outra sessão (outro livro, ou ligada pelo audiobook): re-atrela à sessão nova na
        // hora e deixa pendente a pergunta de manter (a tela mostra). Só vale quando esta sessão passa a ser
        // a vigente (o bridge ainda aponta para outra, ou para nenhuma): o avanço automático do próprio manager
        // também chama play(), e aí não pode roubar a soneca que foi ligada para outro livro (ex.: no leitor
        // B, com A tocando no fundo). A fila "Ler tudo" troca de livro no mesmo manager, então também não entra.
        val sessaoNova = callbacks.sessaoNova()
        val sonecaDeOutraSessao = sonecaPedeConfirmacaoNaTroca(
            SleepTimerManager.isActive, SleepTimerManager.armedToken, sessionToken
        )
        if (sessaoNova && sonecaDeOutraSessao) SleepTimerManager.assumirSessaoNova(sessionToken)
        // Leitura guiada e audiobook nunca ficam abertos juntos.
        AudioPlayerService.fecharSeAberto()
        // Outro livro ainda em leitura guiada (aberto antes deste e deixado tocando): só agora ele para, porque o
        // usuário pediu para ouvir este. Um player por vez.
        callbacks.liberarManagerAnterior()
        // Mantém o processo vivo em 2º plano e exibe a notificação de mídia (#4).
        // activate() publica manager+token+trackName+caminho numa única escrita atômica.
        callbacks.ativarNaBridge()
        // O estado de "foreground ativo" mora no próprio serviço (companion volátil), não
        // numa instância do manager — cada troca de livro cria um GuidedPlayerManager novo,
        // e um campo de instância aqui resetaria implicitamente a cada troca, disparando
        // start() de novo mesmo com o serviço já rodando. Ver GuidedReadingService.ativo.
        // Serviço vivo mas preso a outra sessão (livro anterior): pede para acompanhar esta.
        if (!GuidedReadingService.ativo || GuidedReadingService.tokenObservado != sessionToken) {
            runCatching { GuidedReadingService.start(context) }
                .onFailure { CrashLogWriter.log(it, "GuidedPlayerManager.iniciarServico") }
        }
    }
}
