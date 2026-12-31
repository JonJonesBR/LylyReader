package com.jonjonesbr.audiobookgen.service

/**
 * Toca uma oração do modo oração da leitura guiada e mede quanto ela levou, para o diagnóstico. Saiu do
 * [GuidedPlayerManager]: a ordem das chamadas é a mesma de antes (trecho na sequência, espera, fator de fala, tocar,
 * medir). Recebe o estado da leitura só por [Callbacks].
 */
internal class UnidadeDeOracaoNaGuiada(
    private val player: PlayerDaGuiada,
    private val sequencia: SequenciaDeTrechos,
    private val perfil: PerfilDaLeituraGuiada,
    private val callbacks: Callbacks
) {
    /** Estado do GuidedPlayerManager que a reprodução da oração lê. */
    class Callbacks(
        val comandos: () -> Long,
        val multiplicadorVelocidade: () -> Float,
        val vozEMotorAtuais: () -> Pair<String, String>,
        val aguardarRetomada: suspend () -> Unit
    )

    /** Toca [unidade] e devolve a medida; `null` se o trecho não chegou a tocar. */
    suspend fun tocar(unidade: UnidadeParaReproduzir, aoIniciar: () -> Unit): ResultadoDaUnidade? {
        val (_, motorAtual) = callbacks.vozEMotorAtuais()
        sequencia.apontarTrecho(
            unidade.oracao.charsAcumulados,
            unidade.oracao.texto.length,
            carregarPalavrasEdge(
                motorAtual, unidade.arquivo, unidade.oracao.texto, unidade.oracao.charsAcumulados
            )
        )
        callbacks.aguardarRetomada()
        sequencia.criarEspera()
        val fatorFala = perfil.fatorDaFala(
            unidade.perfilVozPersonagem,
            unidade.partesDasFalas,
            unidade.oracao.charsAcumulados,
            unidade.oracao.texto.length,
            unidade.totalDasOracoes
        )
        val comandosAntes = callbacks.comandos()
        // Só o multiplicador muda ao vivo (ação do usuário); speedVal é fixo dentro do parágrafo.
        // Não usar currentBaseSpeed aqui: ele é trocado logo abaixo, no 1º trecho do parágrafo.
        val multiplicadorAntes = callbacks.multiplicadorVelocidade()
        val inicioTocarNs = System.nanoTime()
        // A velocidade com que o trecho começou: uma mudança ao vivo durante o trecho não vale para ele.
        val velocidadeAplicada = unidade.speedVal * multiplicadorAntes * fatorFala
        val tocou = player.tocarEAguardarFim(unidade.arquivo, velocidadeAplicada, unidade.oracao.texto, aoIniciar)
        if (!tocou) return null
        val tocouMs = (System.nanoTime() - inicioTocarNs) / DiagnosticoDaGuiada.NS_POR_MS_DIAGNOSTICO
        // Se o usuário pausou, mexeu na velocidade ou trocou o trecho no meio, a medida não vale.
        val medicaoValida = callbacks.comandos() == comandosAntes &&
            callbacks.multiplicadorVelocidade() == multiplicadorAntes
        return ResultadoDaUnidade(velocidadeAplicada, tocouMs, medicaoValida)
    }
}
