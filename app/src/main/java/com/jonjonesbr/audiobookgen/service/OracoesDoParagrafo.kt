package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.ehVozSupertonicV3
import com.jonjonesbr.audiobookgen.tts.TrechosSupertonic
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import com.jonjonesbr.audiobookgen.util.OracaoGuia

/** Estes motores serializam os pedidos. A ordem da fila deve acompanhar a da leitura. */
internal fun sintetizaEmSerie(voz: String): Boolean =
    voz.startsWith("supertonic-") || voz.startsWith("pocket-") ||
        voz.startsWith("phonon-") || voz.startsWith("moss-ptbr-") ||
        voz.startsWith("zonos3-") || voz.startsWith("pokka-") || voz.startsWith("neutts-")

/** "Entonação contínua": até quanto juntar frases (o mesmo limite por chamada do Supertonic). */
private const val TETO_ENTONACAO_CONTINUA = TrechosSupertonic.MAX_CHARS

/**
 * Unidades de fala do parágrafo no modo oração. Com a entonação contínua
 * (Supertonic e Pocket, em qualquer ritmo), frases seguidas vão juntas até [TETO_ENTONACAO_CONTINUA]: o motor dá a
 * entonação do trecho todo, em vez de "fechar" a voz em cada ponto. Kokoro fica de fora (mais lento
 * que a fala: unidades maiores atrasariam).
 * O agrupamento é decidido quando o parágrafo é preparado: uma troca de estilo vale só para os não preparados.
 */
internal fun oracoesDoParagrafo(texto: String, voz: String): List<OracaoGuia> {
    val oracoes = DivisorDeOracoes.dividirEmOracoes(texto)
    val continua = voz.startsWith("supertonic-") || voz.startsWith("pocket-") ||
        voz.startsWith("phonon-") || voz.startsWith("zonos3-") || voz.startsWith("pokka-") || voz.startsWith("neutts-")
    val agrupadas = if (continua) {
        DivisorDeOracoes.agruparOracoesCurta(oracoes, TETO_ENTONACAO_CONTINUA, TETO_ENTONACAO_CONTINUA)
    } else {
        DivisorDeOracoes.agruparOracoesCurta(oracoes)
    }
    // Supertonic: frase longa vira partes de até MAX_CHARS, para a síntese à frente não esperar a frase toda.
    // A V3 cortava em 90, o que punha pausas no meio de frases sem vírgula; agora usa o mesmo teto da V2.
    return if (voz.startsWith("supertonic-")) {
        val partes = DivisorDeOracoes.partirLongas(agrupadas, TrechosSupertonic.MAX_CHARS)
        if (ehVozSupertonicV3(voz)) TrechosSupertonic.marcarContinuacoes(partes) else partes
    } else {
        agrupadas
    }
}
