package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SupertonicArquivosTest {

    @get:Rule
    val pasta = TemporaryFolder()

    @Test
    fun `cada versao tem os 16 arquivos com tamanho e sha256 validos`() {
        for (versao in listOf("v1", "v2", "v3")) {
            val specs = SupertonicArquivos.specsDa(versao)
            assertEquals(16, specs.size)
            assertTrue(specs.containsKey("onnx/vocoder.onnx"))
            assertTrue(specs.containsKey("voice_styles/F5.json"))
            specs.values.forEach { spec ->
                assertTrue(spec.bytes > 0)
                assertTrue(Regex("[0-9a-f]{64}").matches(spec.sha256))
            }
        }
        assertTrue(SupertonicArquivos.specsDa("v9").isEmpty())
    }

    @Test
    fun `arquivo so confere quando tamanho e sha256 batem`() {
        val arquivo = pasta.newFile("a.json").apply { writeText("abc") }
        val certo = SupertonicArquivos.Spec(
            bytes = 3L,
            sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        )
        assertTrue(SupertonicAssetManager.arquivoConfere(arquivo, certo))
        assertFalse(SupertonicAssetManager.arquivoConfere(arquivo, certo.copy(bytes = 4L)))
        assertFalse(SupertonicAssetManager.arquivoConfere(arquivo, certo.copy(sha256 = "0".repeat(64))))
        assertTrue(SupertonicAssetManager.arquivoConfere(arquivo, null))
    }
}
