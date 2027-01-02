package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletaLeitorTest {

    @Test
    fun `papel nulo mantem a paleta original do tema`() {
        val escura = paletaDoLeitor(TemaLeitura.ESCURO)
        assertEquals(escura, paletaComPapel(escura, null))
    }

    @Test
    fun `papel claro sobre tema escuro troca barras e texto para contraste claro`() {
        val base = paletaDoLeitor(TemaLeitura.ESCURO)
        val papelClaro = 0xFFFFFBF0.toInt()
        val adaptada = paletaComPapel(base, papelClaro)
        assertEquals(papelClaro, adaptada.fundo)
        assertTrue(adaptada.clara)
        assertEquals(0xFF222222.toInt(), adaptada.texto)
        assertNotEquals(papelClaro, adaptada.superficie)
    }

    @Test
    fun `papel escuro sobre tema claro troca barras e texto para contraste escuro`() {
        val base = paletaDoLeitor(TemaLeitura.CLARO)
        val papelEscuro = 0xFF101820.toInt()
        val adaptada = paletaComPapel(base, papelEscuro)
        assertEquals(papelEscuro, adaptada.fundo)
        assertFalse(adaptada.clara)
        assertEquals(0xFFE6E6E6.toInt(), adaptada.texto)
        assertNotEquals(papelEscuro, adaptada.superficie)
    }
}
