package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.ReaderUiState

internal class FiltroDeProgresso {
    private var anterior: ReaderUiState? = null

    fun soProgresso(state: ReaderUiState): Boolean {
        val ultimo = anterior
        anterior = state
        return ultimo != null && ultimo.progressPct != state.progressPct &&
            ultimo.copy(progressPct = state.progressPct) == state
    }
}
