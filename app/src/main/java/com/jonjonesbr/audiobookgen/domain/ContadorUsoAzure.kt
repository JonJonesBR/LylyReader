package com.jonjonesbr.audiobookgen.domain

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Faixa de consumo estimado do mês em relação à cota gratuita do Azure Speech. */
enum class NivelUsoAzure { NORMAL, PROXIMO_LIMITE, LIMITE_ATINGIDO }

/** Retrato do consumo local estimado de caracteres no Azure Speech no mês atual. */
data class ResumoUsoAzure(
    val mes: String,
    val caracteres: Long,
    val limite: Long,
    val percentual: Int,
    val nivel: NivelUsoAzure
)

/**
 * Contador local estimado de caracteres enviados ao Azure Speech no mês (cota gratuita de 500 mil/mês).
 * Zera automaticamente quando o mês (`yyyy-MM`) muda.
 */
object ContadorUsoAzure {
    const val LIMITE_GRATUITO_MENSAL = 500_000L
    const val LIMIAR_AVISO_PCT = 80
    private const val CENTO = 100L

    /** Identificador do mês corrente no formato `yyyy-MM` (ex.: `2026-04`). */
    fun chaveMes(
        agoraMillis: Long = System.currentTimeMillis(),
        fuso: TimeZone = TimeZone.getDefault()
    ): String {
        val cal = Calendar.getInstance(fuso).apply { timeInMillis = agoraMillis }
        val ano = cal.get(Calendar.YEAR)
        val mes = cal.get(Calendar.MONTH) + 1
        return String.format(Locale.ROOT, "%04d-%02d", ano, mes)
    }

    /** Soma [novosCaracteres] ao acumulado do [mesAtual], reiniciando se [mesSalvo] for outro mês. */
    fun somar(
        mesSalvo: String,
        acumuladoSalvo: Long,
        novosCaracteres: Int,
        mesAtual: String = chaveMes()
    ): Pair<String, Long> {
        val base = if (mesSalvo == mesAtual) acumuladoSalvo.coerceAtLeast(0L) else 0L
        val delta = novosCaracteres.coerceAtLeast(0).toLong()
        return mesAtual to (base + delta)
    }

    /** Calcula o resumo para exibição na UI, zerando automaticamente quando muda o mês. */
    fun resumo(
        mesSalvo: String,
        acumuladoSalvo: Long,
        mesAtual: String = chaveMes()
    ): ResumoUsoAzure {
        val caracteres = if (mesSalvo == mesAtual) acumuladoSalvo.coerceAtLeast(0L) else 0L
        val percentual = ((caracteres * CENTO) / LIMITE_GRATUITO_MENSAL).toInt()
        val nivel = when {
            caracteres >= LIMITE_GRATUITO_MENSAL -> NivelUsoAzure.LIMITE_ATINGIDO
            percentual >= LIMIAR_AVISO_PCT -> NivelUsoAzure.PROXIMO_LIMITE
            else -> NivelUsoAzure.NORMAL
        }
        return ResumoUsoAzure(
            mes = mesAtual,
            caracteres = caracteres,
            limite = LIMITE_GRATUITO_MENSAL,
            percentual = percentual,
            nivel = nivel
        )
    }
}
