package com.jonjonesbr.audiobookgen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RotuloDaVozDoLivroTest {
    @Test
    fun thiagoEmPortuguesUsaVersaoDaVozMesmoComMotorOnnxCompartilhado() {
        assertEquals("Supertonic 3", rotuloDaVozDoLivro("supertonic-v3-m1-pt", "onnx", "Android"))
        assertEquals("Supertonic 3", rotuloDaVozDoLivro("supertonic-v3-m1", "onnx", "Android"))
        assertEquals("Supertonic 2", rotuloDaVozDoLivro("supertonic-m1", "onnx", "Android"))
    }

    @Test
    fun preservaRotuloTraduzidoDoSistemaEMotorDesconhecido() {
        assertEquals("Sistema", rotuloDaVozDoLivro("pt-BR", "android", "Sistema"))
        assertEquals("outro", rotuloDaVozDoLivro("voz", "outro", "Sistema"))
    }
}
