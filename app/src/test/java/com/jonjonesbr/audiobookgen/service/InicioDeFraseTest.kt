package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import org.junit.Assert.assertEquals
import org.junit.Test

class InicioDeFraseTest {
    @Test
    fun cortaApenasAFalaEmCursoEPreservaAsVozesMesmoComTextoRepetido() {
        val texto = "Olá. Olá. Tudo bem? Tudo bem."
        val falas = listOf(
            VoiceAssignedSegment("Olá.", "ana"),
            VoiceAssignedSegment("Olá. Tudo bem?", "bia"),
            VoiceAssignedSegment("Tudo bem.", "ana"),
        )
        val trecho = iniciarNaFrase(texto, texto.indexOf("Tudo"), falas)
        assertEquals("Tudo bem? Tudo bem.", trecho.texto)
        assertEquals(listOf(VoiceAssignedSegment("Tudo bem?", "bia"), falas.last()), trecho.falas)
        assertEquals("Tudo", texto.substring(trecho.palavra(0..3)!!))
        assertEquals(1f, trecho.progresso(1f), 0f)
    }

    @Test
    fun planoIncompativelOuPosicaoInvalidaMantemParagrafoInteiro() {
        val texto = "Olá. Tudo bem?"
        val plano = listOf(VoiceAssignedSegment("Outra fala", "ana"))
        assertEquals(InicioDeFrase(texto, 0, plano), iniciarNaFrase(texto, 5, plano))
        assertEquals(InicioDeFrase(texto, 0, null), iniciarNaFrase(texto, texto.length, null))
    }
}
