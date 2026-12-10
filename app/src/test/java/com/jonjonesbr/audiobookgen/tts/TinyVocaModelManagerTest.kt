package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyVocaModelManagerTest {

    @Test
    fun `url de cada arquivo aponta para a pasta do pacote no repositorio`() {
        val raiz = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/tiny-voca"
        val haple = TinyVocaVozes.pacote(TinyVocaVozes.PACOTE_HAPLE)!!
        val semfence = TinyVocaVozes.pacote(TinyVocaVozes.PACOTE_SEMFENCE)!!
        assertEquals("$raiz/haple/tiny-voca-ptbr.onnx", TinyVocaModelManager.url(haple, "tiny-voca-ptbr.onnx"))
        assertEquals("$raiz/semfence/model.onnx", TinyVocaModelManager.url(semfence, "model.onnx"))
    }

    @Test
    fun `parseSha256Sums le hash e nome, com asterisco e ponto-barra`() {
        val h1 = "a".repeat(64)
        val h2 = "B".repeat(64)
        val mapa = parseSha256Sums("$h1  model.onnx\n$h2 *./LICENSE\nlixo\n")
        assertEquals(mapOf("model.onnx" to h1, "LICENSE" to "b".repeat(64)), mapa)
    }
}
