package com.jonjonesbr.audiobookgen.domain

/** Resultado de uma mudança no estado de chamada do sistema para a leitura guiada. */
enum class AcaoInterrupcao {
    NENHUMA,
    PAUSAR,
    RETOMAR,
}

/**
 * Política pura de pausa e retomada automática da leitura guiada frente a interrupções
 * (foco de áudio e chamada) e comandos explícitos do usuário.
 *
 * Autoriza retomada apenas para o [sessionToken] que estava reproduzindo quando a interrupção
 * começou, e somente quando nenhum outro motivo de bloqueio permanecer ativo.
 */
class PoliticaRetomadaGuiada {
    private var aguardandoFoco: Boolean = false
    private var emChamada: Boolean = false
    private var tokenAutorizado: Long? = null

    val esperaFoco: Boolean get() = aguardandoFoco
    val esperaChamada: Boolean get() = emChamada
    val tokenComRetomada: Long? get() = tokenAutorizado

    /**
     * Invalida qualquer retomada automática (pausa manual na UI, notificação ou MediaSession,
     * stop, perda permanente de foco, fone desconectado ou soneca). Mantém [emChamada] porque
     * uma chamada do sistema pode continuar ativa após a pausa explícita do usuário.
     */
    fun cancelarRetomada() {
        aguardandoFoco = false
        tokenAutorizado = null
    }

    /** Limpa todo o estado ao encerrar a sessão ou destruir o serviço. */
    fun limparTudo() {
        aguardandoFoco = false
        emChamada = false
        tokenAutorizado = null
    }

    /** Troca de sessão observada: ganho ou fim de chamada antigo nunca autoriza sessão nova. */
    fun aoTrocarSessao(novoToken: Long?) {
        if (tokenAutorizado != null && tokenAutorizado != novoToken) {
            aguardandoFoco = false
            tokenAutorizado = null
        }
    }

    /** Foco concedido diretamente ao iniciar ou retomar: não aguarda foco pendente antigo. */
    fun aoConcederFoco() {
        aguardandoFoco = false
        tokenAutorizado = null
    }

    /** Pedido de foco adiado pelo sistema: autoriza retomar quando o foco vier para [token]. */
    fun aoFocoAdiado(token: Long) {
        aguardandoFoco = true
        tokenAutorizado = token
    }

    /**
     * Perda de foco temporária ou permanente.
     * Devolve `true` se o serviço deve pausar a reprodução agora.
     */
    fun aoPerderFoco(
        retomarDepois: Boolean,
        token: Long?,
        tocando: Boolean,
    ): Boolean {
        if (!retomarDepois) {
            cancelarRetomada()
            return tocando
        }
        if (token != null && (tocando || tokenAutorizado == token)) {
            aguardandoFoco = true
            tokenAutorizado = token
        }
        return tocando
    }

    /**
     * Ganho de foco assíncrono vindo do sistema.
     * Devolve `true` somente se a mesma sessão autorizada estiver pausada e sem chamada ativa.
     */
    fun aoGanharFoco(tokenAtual: Long?, pausado: Boolean): Boolean {
        var retomar = false
        if (aguardandoFoco) {
            aguardandoFoco = false
            if (!emChamada) {
                val autorizado = tokenAutorizado
                tokenAutorizado = null
                retomar = autorizado != null && autorizado == tokenAtual && pausado
            }
        }
        return retomar
    }

    /**
     * Mudança do modo de áudio do sistema (`true` durante toque/ligação/chamada VoIP).
     * Devolve a ação a aplicar na sessão [tokenAtual].
     */
    fun aoMudarChamada(
        chamadaAtiva: Boolean,
        tokenAtual: Long?,
        tocando: Boolean,
        pausado: Boolean,
    ): AcaoInterrupcao {
        var acao = AcaoInterrupcao.NENHUMA
        if (chamadaAtiva) {
            emChamada = true
            if (tokenAtual != null && (tocando || tokenAutorizado == tokenAtual)) {
                tokenAutorizado = tokenAtual
            }
            if (tocando) acao = AcaoInterrupcao.PAUSAR
        } else if (emChamada) {
            emChamada = false
            if (!aguardandoFoco) {
                val autorizado = tokenAutorizado
                tokenAutorizado = null
                if (autorizado != null && autorizado == tokenAtual && pausado) {
                    acao = AcaoInterrupcao.RETOMAR
                }
            }
        }
        return acao
    }
}
