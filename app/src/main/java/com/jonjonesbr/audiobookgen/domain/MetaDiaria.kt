package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.data.StatsStore.DiaStats

val DiaStats.minutosTotais: Int get() = minutosLidos + minutosOuvidos

/** A meta atual serve de referência para toda a semana, sem regravar o histórico. */
class MetaDiaria private constructor(val minutos: Int) {
    fun restantes(dia: DiaStats): Int = (minutos - dia.minutosTotais).coerceAtLeast(0)

    fun atingida(dia: DiaStats): Boolean = restantes(dia) == 0

    companion object {
        const val MAX_MINUTOS = 24 * 60

        fun deMinutos(valor: Int): MetaDiaria? = if (valor in 1..MAX_MINUTOS) MetaDiaria(valor) else null
    }
}
