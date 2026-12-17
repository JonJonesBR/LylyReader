package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.util.OracaoGuia
import org.junit.Assert.assertEquals
import org.junit.Test

class JanelaSupertonicTest {
    private fun frases(tamanho: Int) = List(6) { OracaoGuia("a".repeat(tamanho), it * tamanho) }

    @Test fun reservaAcompanhaDuracaoERitmo() {
        assertEquals(2, JanelaSupertonic.profundidade(frases(90), 0, 1f))
        assertEquals(3, JanelaSupertonic.profundidade(frases(50), 0, 1f))
        assertEquals(4, JanelaSupertonic.profundidade(frases(50), 0, 1.5f))
        assertEquals(4, JanelaSupertonic.profundidade(frases(10), 0, 1f))
    }

    @Test fun respeitaFimDoParagrafo() {
        assertEquals(1, JanelaSupertonic.profundidade(frases(10), 4, 1f))
        assertEquals(0, JanelaSupertonic.profundidade(frases(10), 5, 1f))
    }
}
