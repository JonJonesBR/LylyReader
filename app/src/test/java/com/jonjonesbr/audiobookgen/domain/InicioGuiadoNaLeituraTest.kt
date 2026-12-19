package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class InicioGuiadoNaLeituraTest {
    @Test fun preservaParagrafoVisivelInclusiveExtremos() {
        assertEquals(0, InicioGuiadoExplicito.indice(0, 5))
        assertEquals(3, InicioGuiadoExplicito.indice(3, 5))
        assertEquals(4, InicioGuiadoExplicito.indice(4, 5))
    }

    @Test fun indiceInvalidoNaoESelecionado() {
        assertEquals(null, InicioGuiadoExplicito.indice(5, 5))
        assertEquals(null, InicioGuiadoExplicito.indice(-1, 5))
    }
}
