package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.URL

class NeuTtsTokenHfTest {
    @Test fun tokenVaiSoParaHuggingFaceEmHttps() {
        assertTrue(deveEnviarTokenHf(URL("https://huggingface.co/modelo/arquivo.gguf")))
        assertTrue(deveEnviarTokenHf(URL("https://cdn-lfs.huggingface.co/arquivo.gguf")))
        assertFalse(deveEnviarTokenHf(URL("https://evilhuggingface.co/arquivo.gguf")))
        assertFalse(deveEnviarTokenHf(URL("http://huggingface.co/modelo/arquivo.gguf")))
        assertFalse(deveEnviarTokenHf(URL("https://outro.com/arquivo.gguf")))
    }

    @Test fun httpEhRecusadoAntesDeQualquerEnvio() {
        assertThrows(IOException::class.java) { exigirHttps(URL("http://huggingface.co/modelo")) }
        assertThrows(IOException::class.java) { exigirHttps(URL("http://outro.com/arquivo")) }
        exigirHttps(URL("https://huggingface.co/modelo"))
    }
}
