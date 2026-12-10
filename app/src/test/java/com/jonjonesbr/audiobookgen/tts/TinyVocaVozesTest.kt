package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyVocaVozesTest {

    @Test
    fun `ids de voz mapeiam para o pacote e o indice certos`() {
        assertEquals(TinyVocaVozes.PACOTE_HAPLE, TinyVocaVozes.pacoteDaVoz("tinyvoca-haple-f"))
        assertEquals(TinyVocaVozes.PACOTE_HAPLE, TinyVocaVozes.pacoteDaVoz("tinyvoca-haple-m"))
        assertEquals(TinyVocaVozes.PACOTE_SEMFENCE, TinyVocaVozes.pacoteDaVoz("tinyvoca-semfence-f"))
        assertEquals(0, TinyVocaVozes.spec("tinyvoca-semfence-f")?.indiceVoz)
        assertEquals(1, TinyVocaVozes.spec("tinyvoca-semfence-m")?.indiceVoz)
    }

    @Test
    fun `ehTinyVoca reconhece so as vozes do pacote`() {
        assertTrue(TinyVocaVozes.ehTinyVoca("tinyvoca-haple-m"))
        assertFalse(TinyVocaVozes.ehTinyVoca("kokoro-pf-dora"))
        assertNull(TinyVocaVozes.pacoteDaVoz("outra"))
    }

    @Test
    fun `cada pacote traz o onnx entre os arquivos e o SHA256SUMS`() {
        TinyVocaVozes.pacotes.forEach { p ->
            assertTrue(p.modelo in p.arquivos)
            assertTrue(TinyVocaVozes.ARQUIVO_SHA256SUMS in p.arquivos)
            assertEquals(64, p.sha256Modelo.length)
            assertTrue(TinyVocaVozes.bytesDoPacote(p.id) > 0L)
        }
        assertEquals(0L, TinyVocaVozes.bytesDoPacote("inexistente"))
    }
}
