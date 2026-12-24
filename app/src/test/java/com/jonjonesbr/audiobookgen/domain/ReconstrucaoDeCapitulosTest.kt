package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconstrucaoDeCapitulosTest {
    @Test fun mantemOrdemEExtremosIgnorandoCapitulosVaziosOuForaDaLista() {
        val capitulos = List(4) { Capitulo("Cap $it", 7, 9) }
        val paragrafos = listOf(-1, 0, 0, 2, 4, 3, 3).map { Paragrafo("a", 0, it) }
        assertEquals(
            listOf(Capitulo("Cap 0", 1, 2), Capitulo("Cap 2", 3, 3), Capitulo("Cap 3", 5, 6)),
            reconstruirCapitulos(capitulos, paragrafos)
        )
        assertEquals(emptyList<Capitulo>(), reconstruirCapitulos(capitulos, emptyList()))
    }
}
