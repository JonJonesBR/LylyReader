package com.jonjonesbr.audiobookgen.ui.apoio

import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs

const val FONTE_GRANDE = 1.3f
const val FONTE_AMPLIADA = 1.5f
private const val TEMPO_DA_FONTE_MS = 10_000L
private const val INTERVALO_DA_FONTE_MS = 50L
private const val FOLGA_DA_ESCALA = 0.01f

/**
 * Muda a fonte do sistema e espera a mudança chegar ao app. No emulador ela já levou 2 s: sem a espera, o Leitor
 * abria antes e era recriado no meio do teste. Chamar antes de abrir o Leitor; o [RegrasDoLeitor] restaura no fim.
 */
fun RegrasDoLeitor.definirFonteDoSistema(escala: Float) {
    comandoDoShell("settings put system font_scale $escala")
    esperarFonteDoSistema(escala)
}

/** Espera o app receber a [escala] da fonte. Se ela não chegar no tempo limite, segue: o teste acusa o que faltar. */
internal fun esperarFonteDoSistema(escala: Float) {
    val recursos = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext.resources
    val fim = System.currentTimeMillis() + TEMPO_DA_FONTE_MS
    while (abs(recursos.configuration.fontScale - escala) > FOLGA_DA_ESCALA && System.currentTimeMillis() < fim) {
        Thread.sleep(INTERVALO_DA_FONTE_MS)
    }
}
