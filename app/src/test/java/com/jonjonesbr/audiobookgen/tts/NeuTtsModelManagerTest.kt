package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NeuTtsModelManagerTest {
    @Test fun parseSha256SumsExtraiHashesValidosEIgnoraComentarios() {
        val hashA = "a".repeat(64)
        val hashB = "0123456789abcdef".repeat(4)
        val conteudo = """
            # comentário
            $hashA  neutts-backbone-q8_0.gguf
            ${hashB.uppercase()} *dir/neutts-decoder-q8_0.gguf
            invalido neutts-voice-encoder-q8_0.gguf
        """.trimIndent()
        val mapa = NeuTtsDownloader.parseSha256Sums(conteudo)
        assertEquals(
            mapOf(
                "neutts-backbone-q8_0.gguf" to hashA,
                "neutts-decoder-q8_0.gguf" to hashB,
            ),
            mapa,
        )
    }

    @Test fun validarCabecalhoGgufAceitaSoMagicCorreto() {
        val dir = createTempDir(prefix = "neutts-gguf")
        try {
            val valido = File(dir, "ok.gguf").apply { writeBytes("GGUF\u0003\u0000\u0000\u0000".toByteArray()) }
            val invalido = File(dir, "html.gguf").apply { writeBytes("<html>403</html>".toByteArray()) }
            val ausente = File(dir, "nao-existe.gguf")
            assertTrue(NeuTtsDownloader.validarCabecalhoGguf(valido))
            assertFalse(NeuTtsDownloader.validarCabecalhoGguf(invalido))
            assertFalse(NeuTtsDownloader.validarCabecalhoGguf(ausente))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun mapearErroHttpHfClassifica401E403() {
        val e401 = NeuTtsDownloader.mapearErroHttpHf(401)
        val e403 = NeuTtsDownloader.mapearErroHttpHf(403)
        assertEquals(NeuTtsModelManager.TipoErroHf.TOKEN_INVALIDO, e401?.tipo)
        assertEquals(NeuTtsModelManager.TipoErroHf.TERMOS_NAO_ACEITOS, e403?.tipo)
        assertNull(NeuTtsDownloader.mapearErroHttpHf(200))
        assertNull(NeuTtsDownloader.mapearErroHttpHf(500))
    }
}
