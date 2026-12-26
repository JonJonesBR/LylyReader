package com.jonjonesbr.audiobookgen.domain

import android.os.Build
import android.os.PowerManager

/** Pausa de resfriamento e redução de carga conforme estado térmico e economia de bateria. */
data class DescansoTermico(val pausaEntreBlocosMs: Int, val reduzirCarga: Boolean)

/**
 * Política térmica e de bateria para conversões longas em segundo plano ([ConversionWorker]).
 * Mantém velocidade máxima quando o aparelho está frio e fora da economia de bateria,
 * inserindo pausas curtas entre blocos locais sob alerta térmico ou economia de bateria.
 */
object PoliticaTermicaConversao {
    private const val PAUSA_NENHUMA_MS = 0
    private const val PAUSA_LEVE_MS = 200
    private const val PAUSA_MODERADA_MS = 500
    private const val PAUSA_SEVERA_MS = 1_500

    fun calcularDescanso(
        sdkInt: Int,
        statusTermico: Int,
        modoEconomiaBateria: Boolean
    ): DescansoTermico {
        val termico = if (sdkInt >= Build.VERSION_CODES.Q) statusTermico else PowerManager.THERMAL_STATUS_NONE
        return when {
            termico >= PowerManager.THERMAL_STATUS_SEVERE ->
                DescansoTermico(PAUSA_SEVERA_MS, reduzirCarga = true)
            termico == PowerManager.THERMAL_STATUS_MODERATE ->
                DescansoTermico(PAUSA_MODERADA_MS, reduzirCarga = true)
            termico == PowerManager.THERMAL_STATUS_LIGHT || modoEconomiaBateria ->
                DescansoTermico(PAUSA_LEVE_MS, reduzirCarga = false)
            else -> DescansoTermico(PAUSA_NENHUMA_MS, reduzirCarga = false)
        }
    }
}
