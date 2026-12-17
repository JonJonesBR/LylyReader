package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.PlanoDeAntecipacao
import com.jonjonesbr.audiobookgen.tts.TrechosSupertonic
import com.jonjonesbr.audiobookgen.util.OracaoGuia

/** Mantém uma reserva estimada de fala, sem paralelizar chamadas ao motor nativo. */
internal object JanelaSupertonic {
    private const val MINIMO = 2
    private const val MAXIMO = 4
    private const val RESERVA_S = 15f

    /** Primeiro ponto em que todas as orações restantes já cabem na fila serial. */
    fun gatilhoDoProximo(oracoes: List<OracaoGuia>, velocidade: Float): Int {
        val inicio = (oracoes.lastIndex - MAXIMO).coerceAtLeast(0)
        return (inicio..oracoes.lastIndex).firstOrNull { atual ->
            atual + profundidade(oracoes, atual, velocidade) == oracoes.lastIndex
        } ?: oracoes.lastIndex
    }

    fun profundidade(oracoes: List<OracaoGuia>, atual: Int, velocidade: Float): Int {
        var segundos = 0f
        var quantidade = 0
        val limite = minOf(MAXIMO, oracoes.lastIndex - atual)
        while (quantidade < limite && (quantidade < MINIMO || segundos < RESERVA_S * velocidade)) {
            quantidade++
            val letras = TrechosSupertonic.letras(oracoes[atual + quantidade].texto)
            segundos += PlanoDeAntecipacao.estimarSegundosPorLetras(letras)
        }
        return quantidade
    }
}
