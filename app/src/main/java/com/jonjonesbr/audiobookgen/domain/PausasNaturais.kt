package com.jonjonesbr.audiobookgen.domain

import kotlin.random.Random

/**
 * Pausas da leitura guiada que imitam um narrador humano: a duração depende de como o trecho termina
 * (vírgula, ponto, pergunta, reticências), cresce depois de frases longas (o fôlego) e no fim do parágrafo,
 * e varia um pouco a cada vez, para a narração não soar mecânica. Regras puras: o sorteio entra por [Random].
 *
 * Os valores são para a velocidade 1.0; com a leitura acelerada as pausas encurtam na mesma proporção.
 */
object PausasNaturais {

    /** Faixa de uma pausa, em ms na velocidade 1.0. */
    private data class Faixa(val minimo: Int, val maximo: Int)

    private val RETICENCIAS = Faixa(650, 1050)
    private val PERGUNTA_OU_EXCLAMACAO = Faixa(450, 750)
    private val PONTO = Faixa(380, 650)
    private val DOIS_PONTOS = Faixa(280, 450)
    private val VIRGULA = Faixa(150, 300)
    private val SEM_PONTUACAO = Faixa(250, 400)
    private val FIM_DE_PARAGRAFO = Faixa(800, 1300)
    /** Parágrafo curto (uma fala de diálogo, por exemplo): a troca é mais rápida. */
    private val FIM_DE_PARAGRAFO_CURTO = Faixa(500, 850)
    private const val TITULO_MIN_MS = 1050
    private const val TITULO_MAX_MS = 1550
    private const val SUBTITULO_MIN_MS = 850
    private const val SUBTITULO_MAX_MS = 1250
    private const val SEPARADOR_MIN_MS = 1100
    private const val SEPARADOR_MAX_MS = 1600

    /** Título de capítulo: pausa mais longa e solene antes da narrativa. */
    private val FIM_DE_TITULO = Faixa(TITULO_MIN_MS, TITULO_MAX_MS)
    /** Subtítulo ou seção intermediária. */
    private val FIM_DE_SUBTITULO = Faixa(SUBTITULO_MIN_MS, SUBTITULO_MAX_MS)
    /** Separador de cena (`* * *`, `— — —`): silêncio narrativo sem sintetizar pontuação. */
    private val PAUSA_SEPARADOR = Faixa(SEPARADOR_MIN_MS, SEPARADOR_MAX_MS)
    /** Respiro a mais depois de frase longa. */
    private val FOLEGO = Faixa(80, 220)

    private const val FRASE_LONGA_CHARS = 140
    private const val PARAGRAFO_CURTO_CHARS = 60
    private const val VELOCIDADE_MIN = 0.5f
    private const val VELOCIDADE_MAX = 2f
    private const val FECHAMENTOS = "\"'”’»)]—–- "

    /**
     * Pausa extra entre duas partes da mesma frase longa: nenhuma. As bordas que o acabamento deixa em cada
     * parte e a troca de arquivo no player já separam as partes; os 0,1 s de antes somavam uma pausa no meio
     * da frase.
     */
    const val PAUSA_CONTINUACAO_MS = 0

    /** Pausa entre partes de uma frase longa (ver [PAUSA_CONTINUACAO_MS]), escalada pela velocidade. */
    fun aposContinuacao(velocidade: Float = 1f): Int = escalar(PAUSA_CONTINUACAO_MS, velocidade)

    /** Pausa depois de um trecho dentro do parágrafo (frase ou oração). */
    fun aposTrecho(
        texto: String,
        velocidade: Float = 1f,
        aleatorio: Random = Random.Default,
        fator: Float = 1f
    ): Int {
        val base = sortear(faixaDoFinal(texto), aleatorio)
        val folego = if (texto.trim().length > FRASE_LONGA_CHARS) sortear(FOLEGO, aleatorio) else 0
        return escalar(base + folego, velocidade, fator)
    }

    /** Pausa no fim do parágrafo, depois do seu último trecho, considerando o papel editorial. */
    fun aposParagrafo(
        textoDoParagrafo: String,
        velocidade: Float = 1f,
        aleatorio: Random = Random.Default,
        fator: Float = 1f,
        tipo: TipoParagrafo = TipoParagrafo.CORPO
    ): Int {
        val faixa = when (tipo) {
            TipoParagrafo.TITULO -> FIM_DE_TITULO
            TipoParagrafo.SUBTITULO -> FIM_DE_SUBTITULO
            TipoParagrafo.SEPARADOR -> PAUSA_SEPARADOR
            else -> if (textoDoParagrafo.trim().length < PARAGRAFO_CURTO_CHARS) {
                FIM_DE_PARAGRAFO_CURTO
            } else {
                FIM_DE_PARAGRAFO
            }
        }
        val doFinal = sortear(faixaDoFinal(textoDoParagrafo), aleatorio)
        return escalar(maxOf(sortear(faixa, aleatorio), doFinal), velocidade, fator)
    }

    /** Silêncio natural no lugar de um separador de cena (`* * *`, `— — —`). */
    fun pausaDeSeparador(
        velocidade: Float = 1f,
        aleatorio: Random = Random.Default,
        fator: Float = 1f
    ): Int = escalar(sortear(PAUSA_SEPARADOR, aleatorio), velocidade, fator)

    private fun faixaDoFinal(texto: String): Faixa {
        val semFechamentos = texto.trimEnd { it.isWhitespace() || it in FECHAMENTOS }
        return when {
            semFechamentos.endsWith("…") || semFechamentos.endsWith("...") -> RETICENCIAS
            semFechamentos.endsWith("?") || semFechamentos.endsWith("!") -> PERGUNTA_OU_EXCLAMACAO
            semFechamentos.endsWith(".") -> PONTO
            semFechamentos.endsWith(":") || semFechamentos.endsWith(";") -> DOIS_PONTOS
            semFechamentos.endsWith(",") -> VIRGULA
            else -> SEM_PONTUACAO
        }
    }

    /** Média de dois sorteios: valores do meio da faixa saem mais que os extremos, como na fala real. */
    private fun sortear(faixa: Faixa, aleatorio: Random): Int {
        val fracao = (aleatorio.nextFloat() + aleatorio.nextFloat()) / 2f
        return faixa.minimo + ((faixa.maximo - faixa.minimo) * fracao).toInt()
    }

    /**
     * Pausa efetiva: a planejada menos o atraso que o player já impõe a cada unidade ([EstimativaDeAtraso]).
     * Nunca negativa: se o atraso é maior que a pausa, não há pausa extra.
     */
    fun descontar(pausaMs: Int, atrasoEstimadoMs: Long): Int =
        (pausaMs - atrasoEstimadoMs).coerceAtLeast(0L).toInt()

    /** Aplica o [fator] de ritmo (ver EstiloDeRitmo) e depois a velocidade: as pausas encurtam ou alongam. */
    private fun escalar(ms: Int, velocidade: Float, fator: Float = 1f): Int =
        (ms * fator / velocidade.coerceIn(VELOCIDADE_MIN, VELOCIDADE_MAX)).toInt()
}
