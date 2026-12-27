package com.jonjonesbr.audiobookgen.util

import android.content.res.Resources
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.CoresApp
import com.jonjonesbr.audiobookgen.domain.TomApp

private data class Tons(val acento: Int, val menus: Int, val fundo: Int)

private val estilos = mapOf(
    TomApp.ROXO to Tons(R.style.LylyAcentoRoxo, R.style.LylyMenusRoxo, R.style.LylyFundoRoxo),
    TomApp.AZUL to Tons(R.style.LylyAcentoAzul, R.style.LylyMenusAzul, R.style.LylyFundoAzul),
    TomApp.VERDE to Tons(R.style.LylyAcentoVerde, R.style.LylyMenusVerde, R.style.LylyFundoVerde),
    TomApp.ROSA to Tons(R.style.LylyAcentoRosa, R.style.LylyMenusRosa, R.style.LylyFundoRosa),
    TomApp.LARANJA to Tons(R.style.LylyAcentoLaranja, R.style.LylyMenusLaranja, R.style.LylyFundoLaranja),
    TomApp.TURQUESA to Tons(R.style.LylyAcentoTurquesa, R.style.LylyMenusTurquesa, R.style.LylyFundoTurquesa)
)

internal fun Resources.Theme.aplicarTons(cores: CoresApp) {
    estilos[cores.acento]?.let { applyStyle(it.acento, true) }
    estilos[cores.menus]?.let { applyStyle(it.menus, true) }
    estilos[cores.fundo]?.let { applyStyle(it.fundo, true) }
}
