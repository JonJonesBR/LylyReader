package com.jonjonesbr.audiobookgen.tts

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SinteseSemNotasRodapeTest {

    private class CapturadorSintese : TtsSynthesizer {
        var ultimoTexto: String? = null
        override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String {
            ultimoTexto = texto
            return "/tmp/ok.wav"
        }
    }

    @Test
    fun removeMarcadoresQuandoAtivoEPreservaUnidades() = runBlocking {
        val interno = CapturadorSintese()
        val sintese = SinteseSemNotasRodape(interno) { true }

        sintese.synthesize("O terreno tem 50 m² e pertence ao museu[3] desde então¹.", "v", 0)

        assertEquals("O terreno tem 50 m² e pertence ao museu desde então.", interno.ultimoTexto)
    }

    @Test
    fun mantemMarcadoresQuandoDesligado() = runBlocking {
        val interno = CapturadorSintese()
        val sintese = SinteseSemNotasRodape(interno) { false }

        sintese.synthesize("Texto com nota[1].", "v", 0)

        assertEquals("Texto com nota[1].", interno.ultimoTexto)
    }

    @Test
    fun mantemOriginalQuandoTextoTemApenasMarcador() = runBlocking {
        val interno = CapturadorSintese()
        val sintese = SinteseSemNotasRodape(interno) { true }

        sintese.synthesize("[1]", "v", 0)

        assertEquals("[1]", interno.ultimoTexto)
    }
}
