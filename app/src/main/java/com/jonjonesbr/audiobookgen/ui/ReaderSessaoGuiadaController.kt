package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.RegraDeReconexaoGuiada
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge

/**
 * Sessão da leitura guiada ligada a esta tela: reconecta ao manager que já narra o documento (ou cria um novo),
 * aplica a fila "Ler tudo" e cede a tela ao livro que a fila está narrando. Extraído de [ReaderActivity], sem
 * mudar comportamento. Padrão do projeto: activity + callbacks no construtor, sem ler campos da Activity.
 */
class ReaderSessaoGuiadaController(
    private val activity: AppCompatActivity,
    private val callbacks: Callbacks,
) {
    data class Callbacks(
        val obterCaminhoArquivo: () -> String,
        /** Verdadeiro no modo "Ler sem áudio": a sessão guiada não é criada nem conectada. */
        val somenteLeitura: () -> Boolean,
    )

    /** Nulo no modo "Ler sem áudio" (o manager nunca é criado). Todo acesso trata o nulo. */
    var manager: GuidedPlayerManager? = null
        private set

    /** Verdadeiro quando esta tela se reconectou a uma leitura guiada já ativa para este documento. */
    var reconectando = false
        private set

    /** A fila "Ler tudo" já abriu o livro seguinte nesta tela: ela está fechando e não grava mais nada. */
    var livroTrocadoPelaFila = false
        private set

    /**
     * Tela recriada de um livro que a fila já deixou para trás: vai para o livro narrado, antes de criar um manager
     * para o velho. Devolve true quando abriu o livro da fila; o onCreate para aqui. [tokenSalvo] é a sessão guardada
     * no onSaveInstanceState (nulo quando não há estado salvo).
     */
    fun redirecionarSeAFilaAvancou(tokenSalvo: Long?): Boolean {
        if (tokenSalvo != null && !callbacks.somenteLeitura()) {
            val sessao = GuidedPlaybackBridge.manager
            if (sessao != null && tokenSalvo == sessao.sessionToken &&
                RegraDeReconexaoGuiada.leitorFicouParaTras(
                    callbacks.obterCaminhoArquivo(),
                    sessao.caminhoArquivo,
                    sessao.state.value.index,
                    sessao.livrosDeixadosNaFila,
                )
            ) {
                abrirLeitorDoLivroDaFila(sessao)
                return true
            }
        }
        return false
    }

    /** Liga o manager deste livro (ou reconecta ao que já narra este documento). Fora do modo "Ler sem áudio". */
    fun conectar(
        recriada: Boolean, tituloCompleto: String, pythonUseCase: PythonEngineUseCase, filaDaIntent: List<String>?,
    ) {
        // Modo "Ler sem áudio": nenhum manager é criado nem conectado (nem o bridge é tocado).
        if (callbacks.somenteLeitura()) return
        val caminhoArquivo = callbacks.obterCaminhoArquivo()
        // Reconecta ao manager em execução se já houver leitura guiada ativa para ESTE documento
        // (ex.: usuário voltou ao menu e reabriu pelo indicador/notificação). Senão, cria um novo.
        // Usa applicationContext para o manager poder sobreviver ao fim desta Activity.
        // A regra (mesmo documento e index >= 0) fica em RegraDeReconexaoGuiada, testada na JVM.
        val managerExistente = RegraDeReconexaoGuiada.managerParaReconectar(
            GuidedPlaybackBridge.manager,
            { GuidedPlaybackBridge.caminhoArquivo },
            caminhoArquivo
        ) { it.state.value.index }
        val novo: GuidedPlayerManager = if (managerExistente != null) {
            reconectando = true
            managerExistente
        } else {
            // A leitura guiada de OUTRO livro continua tocando: só abrir este livro para ler não a interrompe.
            // Ela é encerrada no primeiro play() deste livro (ver GuidedPlayerManager.play).
            GuidedPlayerManager(activity.applicationContext, pythonUseCase)
        }
        manager = novo
        novo.trackName = tituloCompleto
        novo.caminhoArquivo = caminhoArquivo
        // Reconectando a uma sessão já ativa: os campos acima foram atualizados diretamente no
        // manager (sem passar por play()), então republica a mesma escrita atômica no bridge
        // para não deixar trackName/caminho desalinhados com o token/manager já publicados.
        if (GuidedPlaybackBridge.manager === novo) {
            GuidedPlaybackBridge.activate(novo, tituloCompleto, caminhoArquivo)
        }
        // Fila "Ler tudo": a intent traz os próximos livros. Girando com a guiada tocando, vale a fila que o
        // manager já andou (a da intent original está desatualizada); abrindo de novo pela fila, vale a da intent.
        val usaFila = RegraDeReconexaoGuiada.usaFilaDaIntent(
            temFila = filaDaIntent != null,
            recriada = recriada,
            reconectando = reconectando,
        )
        if (usaFila) filaDaIntent?.let { novo.filaSequencia = it.toList() }
    }

    /**
     * A guiada (fila "Ler tudo") narra outro livro: a tela deste livro cede o lugar ao livro que está sendo narrado.
     */
    fun guiadaEmOutroLivro(): Boolean {
        val caminhoDaGuiada = manager?.caminhoArquivo ?: return false
        return caminhoDaGuiada.isNotEmpty() && caminhoDaGuiada != callbacks.obterCaminhoArquivo()
    }

    /**
     * Fecha esta tela e abre o livro que o manager está narrando, com o restante da fila. A nova tela reconecta ao
     * manager vivo (mesmo documento e index >= 0), então não recomeça a leitura: só mostra o livro atual.
     * Chamado só com a tela visível ou ao voltar a ela, nunca em segundo plano
     * (o Android bloqueia abrir tela de lá).
     */
    fun abrirLeitorDoLivroDaFila(manager: GuidedPlayerManager) {
        if (livroTrocadoPelaFila || activity.isFinishing) return
        livroTrocadoPelaFila = true
        val proximaIntent = Intent(activity, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, manager.caminhoArquivo)
            .putStringArrayListExtra(ReaderActivity.EXTRA_FILA_SEQUENCIA, ArrayList(manager.filaSequencia))
        // BUG REAL (relatado pelo usuário): ReaderActivity é `launchMode="singleTop"` — como
        // esta Activity É a instância no topo da pilha, startActivity() ANTES de finish()
        // fazia o Android tratar como "reentrega de intent" (onNewIntent, não implementado
        // aqui) em vez de abrir o próximo livro. finish() PRIMEIRO marca esta instância como
        // finalizando antes do startActivity() seguinte resolver — o sistema já não a considera
        // "topo da pilha" e cria uma instância nova de verdade (com onCreate rodando do zero
        // pro novo caminho), como esperado.
        activity.finish()
        activity.startActivity(proximaIntent)
    }
}
