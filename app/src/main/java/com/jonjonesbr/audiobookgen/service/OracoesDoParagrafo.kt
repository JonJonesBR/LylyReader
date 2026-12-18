package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.ehVozSupertonicV3
import com.jonjonesbr.audiobookgen.tts.PortuguesV3
import com.jonjonesbr.audiobookgen.tts.TrechosSupertonic
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import com.jonjonesbr.audiobookgen.util.OracaoGuia

/** "Entonação contínua": até quanto juntar frases (o mesmo limite por chamada do Supertonic). */
private const val TETO_ENTONACAO_CONTINUA = TrechosSupertonic.MAX_CHARS

/**
 * Unidades de fala do parágrafo no modo oração. Com a entonação contínua
 * (Supertonic e Pocket, em qualquer ritmo), frases seguidas vão juntas até [TETO_ENTONACAO_CONTINUA]: o motor dá a
 * entonação do trecho todo, em vez de "fechar" a voz em cada ponto. Kokoro fica de fora (mais lento
 * que a fala: unidades maiores atrasariam).
 * O agrupamento é decidido quando o parágrafo é preparado: uma troca de estilo vale só para os não preparados.
 */
internal fun oracoesDoParagrafo(texto: String, voz: String, prefs: AppPrefs): List<OracaoGuia> {
    val perfil = if (ehVozSupertonicV3(voz)) prefs.narracaoV3 else null
    val partes = perfil?.para(voz, texto)?.let { PortuguesV3.dividir(texto, it) } ?: divisaoOriginal(texto, voz)
    // O parágrafo de unidade única usa o texto integral, inclusive os espaços, no cache e no preparo.
    return when {
        partes.size == 1 -> listOf(OracaoGuia(texto, 0, perfilV3 = perfil))
        perfil == null -> partes
        else -> partes.map { it.copy(perfilV3 = perfil) }
    }
}

private fun divisaoOriginal(texto: String, voz: String): List<OracaoGuia> {
    val oracoes = DivisorDeOracoes.dividirEmOracoes(texto)
    val continua = voz.startsWith("supertonic-") || voz.startsWith("pocket-") || voz.startsWith("phonon-")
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
