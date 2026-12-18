package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import com.jonjonesbr.audiobookgen.util.OracaoGuia

/**
 * Regras puras da síntese Supertonic contra palavras e frases puladas.
 *
 * O Supertonic prevê UMA duração para o trecho inteiro e encaixa a fala nesse tempo. Quando a previsão sai
 * curta demais (mais comum em trechos longos), o modelo comprime a fala e pula palavras. Duas defesas:
 * trechos curtos por chamada ([dividir]) e, se o áudio ainda sair rápido demais para o texto, refazer o
 * trecho com mais tempo ([velocidadeParaRefazer]).
 */
object TrechosSupertonic {
    /**
     * Antes eram 500 chars por chamada (o nativo recortava em ~300) e depois 160; trechos longos erram mais
     * a duração.
     */
    const val MAX_CHARS = 120

    /** Letras por segundo (na velocidade 1.0) acima das quais a fala está comprimida demais. */
    const val LETRAS_POR_SEGUNDO_MAX = 18f

    /** Ritmo de leitura natural (letras por segundo na velocidade 1.0) usado ao refazer. */
    const val LETRAS_POR_SEGUNDO_ALVO = 14f

    /** Trechos curtos demais não dão medida confiável (o silêncio das bordas pesa). Antes eram 20. */
    private const val MIN_LETRAS = 12
    private const val VELOCIDADE_MIN_RELATIVA = 0.5f

    /** Divide [texto] em trechos de até [maxChars], por frase e, se preciso, por oração ou palavra. Não perde texto. */
    fun dividir(texto: String, maxChars: Int = MAX_CHARS): List<String> {
        val trechos = mutableListOf<String>()
        val atual = StringBuilder()
        for (oracao in DivisorDeOracoes.dividirEmOracoes(texto)) {
            for (parte in DivisorDeOracoes.partirFrase(oracao.texto, maxChars)) {
                if (atual.isNotEmpty() && atual.length + 1 + parte.length > maxChars) {
                    trechos += atual.toString()
                    atual.clear()
                }
                if (atual.isNotEmpty()) atual.append(' ')
                atual.append(parte)
            }
        }
        if (atual.isNotEmpty()) trechos += atual.toString()
        return trechos
    }

    /** O normalizador nativo acrescenta ponto final a uma palavra solta no fim da entrada.
     * Na V3, sinaliza a continuação com vírgula apenas no texto enviado ao motor.
     */
    internal fun paraContinuar(texto: String): String =
        if (texto.lastOrNull()?.isLetterOrDigit() == true) "$texto," else texto

    internal fun terminaComPausa(texto: String): Boolean =
        texto.trimEnd('"', '”', '’', '\'', ')', '»', '›').lastOrNull()?.let { it in ",;:—–.!?…" } == true

    internal fun marcarContinuacoes(partes: List<OracaoGuia>): List<OracaoGuia> =
        partes.mapIndexed { i, parte ->
            if (partes.getOrNull(i + 1)?.continuacao == true) {
                parte.copy(textoParaSintese = paraContinuar(parte.texto))
            } else {
                parte
            }
        }

    /** Letras (e dígitos) do texto: a medida de quanto há para falar. */
    fun letras(texto: String): Int = texto.count { it.isLetterOrDigit() }

    /** Letras por segundo na velocidade 1.0; null quando o trecho é curto demais para medir. */
    fun ritmo(texto: String, segundos: Float, velocidade: Float): Float? {
        val letras = letras(texto)
        if (segundos <= 0f || velocidade <= 0f || letras < MIN_LETRAS) return null
        return letras / segundos / velocidade
    }

    /**
     * Velocidade para refazer [texto] quando o áudio de [segundos] saiu rápido demais na [velocidade] pedida
     * (sinal de que o modelo pulou palavras); null quando o ritmo é plausível.
     *
     * Com [ritmoTipico] (o ritmo habitual desta voz, ver [RitmoDaVoz]), "rápido demais" é passar dele em
     * [FOLGA_SOBRE_O_TIPICO]: uma voz que fala 13 letras/s e de repente sai a 16 perdeu umas palavras, mesmo
     * abaixo do teto fixo. O refazer mira o ritmo típico (ou [LETRAS_POR_SEGUNDO_ALVO] sem ele).
     */
    fun velocidadeParaRefazer(
        texto: String,
        segundos: Float,
        velocidade: Float,
        ritmoTipico: Float? = null,
        velocidadePedida: Float = velocidade
    ): Float? {
        // O motor prevê duração inversamente proporcional à velocidade. Na V3, mede a fala
        // corrigida contra o pedido original e aplica o novo fator à velocidade já ajustada.
        val ritmo = ritmo(texto, segundos, velocidadePedida) ?: return null
        val limite = ritmoTipico?.let { (it * FOLGA_SOBRE_O_TIPICO).coerceAtMost(LETRAS_POR_SEGUNDO_MAX) }
            ?: LETRAS_POR_SEGUNDO_MAX
        val alvo = ritmoTipico ?: LETRAS_POR_SEGUNDO_ALVO
        return if (ritmo <= limite) {
            null
        } else {
            (velocidade * alvo / ritmo).coerceAtLeast(velocidade * VELOCIDADE_MIN_RELATIVA)
        }
    }

    /**
     * O ritmo passa de 12% do habitual da voz: tido como palavras puladas. Com 18% (antes), uma palavra
     * pulada num trecho de 100 letras passava despercebida.
     */
    const val FOLGA_SOBRE_O_TIPICO = 1.12f

    /** Trechos menores que isto não são divididos ao meio: as metades ficariam curtas demais. */
    private const val MIN_CHARS_PARA_DIVIDIR = 40
    /** Cada metade tem no máximo esta fração do trecho (o corte procura vírgula ou conjunção perto do meio). */
    private const val FRACAO_DA_METADE = 0.6f

    /**
     * Duas metades de [texto] para sintetizar separadas quando o trecho inteiro continua rápido demais mesmo
     * refeito (o modelo segue pulando palavras): trechos menores erram menos a duração. Null quando o trecho é
     * curto demais ou não tem onde cortar.
     */
    fun metades(texto: String): List<String>? {
        if (texto.length < MIN_CHARS_PARA_DIVIDIR) return null
        val limite = (texto.length * FRACAO_DA_METADE).toInt()
        val partes = DivisorDeOracoes.partirFrase(texto, limite)
        return partes.takeIf { it.size == 2 }
    }

    /** Só aloca a emenda se o áudio com pausas superar o tamanho do trecho que já temos. */
    fun emendarSeMaior(partes: List<ByteArray>, pausaAmostras: Int, tamanhoAtual: Int): ByteArray? {
        val pausa = pausaAmostras.coerceAtLeast(0) * Short.SIZE_BYTES
        val tamanho = partes.sumOf { it.size } + pausa * (partes.size - 1).coerceAtLeast(0)
        if (tamanho <= tamanhoAtual) return null
        val saida = ByteArray(tamanho)
        var pos = 0
        partes.forEachIndexed { i, parte ->
            if (i > 0) pos += pausa
            parte.copyInto(saida, pos)
            pos += parte.size
        }
        return saida
    }
}

/**
 * Ritmo habitual (letras/s na velocidade 1.0) de cada voz Supertonic nesta sessão: a mediana dos últimos
 * trechos aceitos. Começa a valer depois de [MINIMO_DE_AMOSTRAS] trechos; antes, vale o teto fixo.
 */
object RitmoDaVoz {
    private const val MINIMO_DE_AMOSTRAS = 5
    private const val MAXIMO_DE_AMOSTRAS = 40
    private val amostras = HashMap<String, ArrayDeque<Float>>()

    @Synchronized
    fun tipico(voz: String): Float? {
        val lista = amostras[voz] ?: return null
        return if (lista.size < MINIMO_DE_AMOSTRAS) null else mediana(lista)
    }

    /** Registra o ritmo de um trecho aceito (plausível). */
    @Synchronized
    fun registrar(voz: String, ritmo: Float) {
        val lista = amostras.getOrPut(voz) { ArrayDeque() }
        lista.addLast(ritmo)
        while (lista.size > MAXIMO_DE_AMOSTRAS) lista.removeFirst()
    }

    @Synchronized
    internal fun limpar() = amostras.clear()

    private fun mediana(valores: Collection<Float>): Float {
        val ordenados = valores.sorted()
        val meio = ordenados.size / 2
        return if (ordenados.size % 2 == 1) ordenados[meio] else (ordenados[meio - 1] + ordenados[meio]) / 2
    }
}
