package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.util.MapeadorPalavraEdge
import com.jonjonesbr.audiobookgen.util.PalavraSincronizada
import kotlinx.coroutines.CompletableDeferred

/**
 * Sequência de trechos do parágrafo em leitura: o modo oração (o parágrafo toca como orações), a espera da oração
 * em curso e o progresso de texto dentro do parágrafo. Saiu do [GuidedPlayerManager], que continua dono de quando
 * cada operação acontece; aqui ficam o estado e as contas.
 */
@Suppress("TooManyFunctions") // operações curtas sobre o mesmo estado
internal class SequenciaDeTrechos {
    // Motores locais tocam o parágrafo como sequência de orações (ver ReproducaoPorOracoes e ReproducaoPorFalantes).
    @Volatile var modoOracoes = false
        private set

    // O laço do modo oração espera aqui o fim do áudio da oração em curso; o player (ou o erro) completa a espera.
    @Volatile private var oracaoCompletada: CompletableDeferred<Unit>? = null

    // Progresso de TEXTO dentro do parágrafo (oração atual → mapeamento para chars).
    private var oracaoCharsInicio = 0
    private var oracaoChars = 0
    private var paragrafoChars = 1

    // Palavras (Edge WordBoundary) do trecho que está tocando; vazia nos demais motores e fora da reprodução.
    @Volatile private var palavrasDoTrecho: List<PalavraSincronizada> = emptyList()

    // Início de frase do parágrafo em leitura: a primeira síntese após uma troca de voz usa só o trecho que falta.
    var trechoInicial = InicioDeFrase("", 0, null)

    /** Tamanho do parágrafo em caracteres (o da entrada no modo oração; 1 antes de qualquer entrada). */
    val charsDoParagrafo: Int get() = paragrafoChars

    /** Entra no modo oração de um parágrafo de [chars] caracteres. */
    fun entrar(chars: Int) {
        modoOracoes = true
        paragrafoChars = chars
    }

    /**
     * Sai do modo oração. Só vale se a reprodução que pediu a saída ainda é a vigente ([geracaoAtual]): uma
     * reprodução cancelada não pode apagar o estado da nova. [limparPalavras] fica falso só no modo falantes.
     */
    fun sair(minhaGeracao: Int, geracaoAtual: Int, limparPalavras: Boolean) {
        if (minhaGeracao != geracaoAtual) return
        modoOracoes = false
        oracaoCompletada = null
        if (limparPalavras) palavrasDoTrecho = emptyList()
    }

    /** Zera a sequência anterior: a reprodução nova assume o controle agora. */
    fun zerar() {
        modoOracoes = false
        oracaoCompletada = null
        palavrasDoTrecho = emptyList()
    }

    /** Aponta o trecho que começa a tocar: onde ele está no parágrafo e, quando houver, as palavras dele. */
    fun apontarTrecho(inicio: Int, chars: Int, palavras: List<PalavraSincronizada>? = null) {
        if (palavras != null) palavrasDoTrecho = palavras
        oracaoCharsInicio = inicio
        oracaoChars = chars
    }

    /** Palavras do trecho que começa, sem mexer no progresso de texto. */
    fun definirPalavras(palavras: List<PalavraSincronizada>) {
        palavrasDoTrecho = palavras
    }

    /** Limpa as palavras do trecho (fim do áudio ou erro do player). */
    fun soltarPalavras() {
        palavrasDoTrecho = emptyList()
    }

    /** Cria a espera da oração que começa a tocar. Só deve ser criada depois de aguardar a retomada da pausa. */
    fun criarEspera() {
        oracaoCompletada = CompletableDeferred()
    }

    /** Segura o laço até o fim do áudio da oração (ou até a espera ser liberada pelo erro). */
    suspend fun aguardarFim() {
        oracaoCompletada?.await()
    }

    /** Fim do áudio da oração: acorda o laço. Devolve false se não havia oração em espera. */
    fun concluirOracao(): Boolean {
        val espera = oracaoCompletada ?: return false
        espera.complete(Unit)
        return true
    }

    /** Erro no trecho: libera a espera da oração (o laço confere a falha e para); sem isso ficava parado. */
    fun liberarEsperaNoErro() {
        oracaoCompletada?.complete(Unit)
    }

    /** Fração do parágrafo (sem limite de 0 a 1) do instante [pctBruto] do arquivo que toca. */
    fun percentualDoParagrafo(pctBruto: Float): Float =
        fracaoDoParagrafo(modoOracoes, oracaoCharsInicio, oracaoChars, paragrafoChars, pctBruto)

    /** Progresso (0 a 1) no livro, a partir da fração do parágrafo. */
    fun progressoNoLivro(fracao: Float): Float =
        trechoInicial.progresso(fracao).coerceIn(0f, 1f)

    /** Intervalo da palavra narrada na posição [pos] (ms) do arquivo, já na numeração do livro. */
    fun palavraNoLivro(pos: Int): IntRange? {
        val palavras = palavrasDoTrecho
        val palavra = if (palavras.isNotEmpty()) {
            MapeadorPalavraEdge.palavraNoInstante(palavras, pos.toLong())
        } else {
            null
        }
        return trechoInicial.palavra(palavra)
    }
}

/**
 * Fração do parágrafo inteiro de um instante do arquivo que toca. No modo oração o arquivo é só um trecho do
 * parágrafo: a fração dele ocupa a faixa de chars [charsInicio, charsInicio + chars) do parágrafo. Fora do modo
 * oração, a fração é a do próprio arquivo. Função pura, testada em SequenciaDeTrechosTest.
 */
internal fun fracaoDoParagrafo(
    modoOracoes: Boolean,
    charsInicio: Int,
    chars: Int,
    paragrafoChars: Int,
    pctBruto: Float
): Float =
    if (modoOracoes) {
        val base = charsInicio.toFloat() / paragrafoChars
        base + (chars.toFloat() / paragrafoChars) * pctBruto
    } else {
        pctBruto
    }
