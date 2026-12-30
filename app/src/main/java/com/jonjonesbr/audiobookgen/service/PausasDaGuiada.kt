package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PausasNaturais
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import com.jonjonesbr.audiobookgen.domain.inferirTipoParagrafo
import kotlin.random.Random

internal fun tipoEfetivoDe(par: Paragrafo?): TipoParagrafo {
    par ?: return TipoParagrafo.CORPO
    return if (par.tipo != TipoParagrafo.CORPO) par.tipo else inferirTipoParagrafo(par.texto)
}

/** Pausa depois de um trecho (frase, oração ou fala), já escalada pela velocidade e pelo estilo de ritmo. */
internal fun pausaAposTrecho(
    texto: String,
    velocidade: Float,
    fator: Float,
    aleatorio: Random = Random.Default
): Int = PausasNaturais.aposTrecho(texto, velocidade, aleatorio = aleatorio, fator = fator)

/** Pausa no fim do parágrafo, conforme o papel editorial dele ([tipo]) e o estilo de ritmo ([fator]). */
internal fun pausaAposParagrafo(
    texto: String,
    velocidade: Float,
    fator: Float,
    tipo: TipoParagrafo,
    aleatorio: Random = Random.Default
): Int = PausasNaturais.aposParagrafo(texto, velocidade, aleatorio = aleatorio, fator = fator, tipo = tipo)
