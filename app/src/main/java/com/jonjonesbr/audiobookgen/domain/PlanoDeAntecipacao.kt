package com.jonjonesbr.audiobookgen.domain

/** Janela adaptativa de antecipação (orçamento de áudio à frente em segundos e limite de parágrafos). */
data class JanelaDeAntecipacao(val orcamentoS: Float, val limiteParagrafos: Int)

/**
 * Quantos parágrafos a leitura guiada prepara à frente do que está tocando (Supertonic, Pocket e Phonon)
 * e quantos parágrafos entram na janela de prefetch dos demais motores.
 * Funções puras: ajustam a janela pelo RTF real medido no aparelho e pelo modo economia de bateria.
 */
object PlanoDeAntecipacao {
    /** Áudio já pronto à frente (contando o que falta do parágrafo atual) até o qual vale preparar mais um. */
    const val ORCAMENTO_AUDIO_A_FRENTE_S = 25f

    /** Máximo de parágrafos preparados à frente, sem contar o que está tocando. */
    const val LIMITE_PARAGRAFOS_A_FRENTE = 4

    /** Ritmo de fala usado só quando a duração do WAV não pode ser lida. */
    const val LETRAS_POR_SEGUNDO = 10f

    private const val RTF_MUITO_RAPIDO = 0.30f
    private const val RTF_MODERADO = 0.70f
    private const val ORCAMENTO_ECONOMIA_S = 10f
    private const val LIMITE_ECONOMIA = 1
    private const val ORCAMENTO_MUITO_RAPIDO_S = 12f
    private const val LIMITE_MUITO_RAPIDO = 2
    private const val ORCAMENTO_MODERADO_S = 18f
    private const val LIMITE_MODERADO = 3

    private const val PREFETCH_ANDROID_PADRAO = 3
    private const val PREFETCH_ONNX_PADRAO = 5
    private const val PREFETCH_ONLINE_PADRAO = 6
    private const val PREFETCH_LOCAL_RAPIDO = 2
    private const val PREFETCH_ONLINE_RAPIDO = 3
    private const val PREFETCH_LOCAL_ECONOMIA = 1
    private const val PREFETCH_ONLINE_ECONOMIA = 2

    /**
     * Vale preparar mais um parágrafo? Sempre pelo menos o próximo (como antes da antecipação), mesmo que o
     * restante do atual já passe do orçamento. Depois disso, para ao atingir o limite de parágrafos ou o
     * orçamento de áudio.
     */
    fun devePreparar(
        segundosProntos: Float,
        paragrafosProntos: Int,
        orcamentoS: Float = ORCAMENTO_AUDIO_A_FRENTE_S,
        limite: Int = LIMITE_PARAGRAFOS_A_FRENTE
    ): Boolean = paragrafosProntos == 0 || (paragrafosProntos < limite && segundosProntos < orcamentoS)

    /**
     * Janela adaptativa para motores com pipeline de orações:
     * - Economia de bateria: 1 parágrafo / 10 s (mínimo de CPU e RAM).
     * - Motor muito rápido (RTF < 0,30, ex.: Phonon): 2 parágrafos / 12 s (quase zero desperdício ao pular).
     * - Motor moderado (RTF < 0,70): 3 parágrafos / 18 s.
     * - Motor lento ou sem medição: padrão completo (4 parágrafos / 25 s).
     */
    fun janelaAdaptativa(rtfMedido: Float?, modoEconomiaBateria: Boolean): JanelaDeAntecipacao = when {
        modoEconomiaBateria -> JanelaDeAntecipacao(ORCAMENTO_ECONOMIA_S, LIMITE_ECONOMIA)
        rtfMedido != null && rtfMedido < RTF_MUITO_RAPIDO ->
            JanelaDeAntecipacao(ORCAMENTO_MUITO_RAPIDO_S, LIMITE_MUITO_RAPIDO)
        rtfMedido != null && rtfMedido < RTF_MODERADO ->
            JanelaDeAntecipacao(ORCAMENTO_MODERADO_S, LIMITE_MODERADO)
        else -> JanelaDeAntecipacao(ORCAMENTO_AUDIO_A_FRENTE_S, LIMITE_PARAGRAFOS_A_FRENTE)
    }

    /** Profundidade da janela de prefetch de parágrafos inteiros (Android, ONNX legado e nuvem). */
    fun profundidadePrefetchParagrafos(
        motorEfetivo: String,
        rtfMedido: Float?,
        modoEconomiaBateria: Boolean
    ): Int {
        val ehLocal = motorEfetivo == "android" || motorEfetivo == "onnx"
        return when {
            modoEconomiaBateria -> if (ehLocal) PREFETCH_LOCAL_ECONOMIA else PREFETCH_ONLINE_ECONOMIA
            rtfMedido != null && rtfMedido < RTF_MUITO_RAPIDO ->
                if (ehLocal) PREFETCH_LOCAL_RAPIDO else PREFETCH_ONLINE_RAPIDO
            motorEfetivo == "android" -> PREFETCH_ANDROID_PADRAO
            motorEfetivo == "onnx" -> PREFETCH_ONNX_PADRAO
            else -> PREFETCH_ONLINE_PADRAO
        }
    }

    /** Duração estimada de um texto de [letras] caracteres, para quando o WAV não pode ser lido. */
    fun estimarSegundosPorLetras(letras: Int): Float = letras / LETRAS_POR_SEGUNDO
}
