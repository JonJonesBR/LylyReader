package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

/**
 * Testes do sha256Hex, que mora no KokoroModelManager.kt e é usado por todos os
 * gerenciadores de modelos para conferir os downloads.
 */
class KokoroModelManagerTest {

    // ── sha256 ───────────────────────────────────────────────────────────────────────────

    @Test
    fun `sha256 de arquivo confere com vetor conhecido`() {
        // sha256("abc") = ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad
        val arquivo = Files.createTempFile("kokoro_sha", ".bin").toFile()
        try {
            arquivo.writeBytes("abc".toByteArray())
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                sha256Hex(arquivo)
            )
        } finally {
            arquivo.delete()
        }
    }

    @Test
    fun `sha256 difere para conteudo alterado`() {
        val a = Files.createTempFile("kokoro_sha_a", ".bin").toFile()
        val b = Files.createTempFile("kokoro_sha_b", ".bin").toFile()
        try {
            a.writeBytes("conteudo original".toByteArray())
            b.writeBytes("conteudo originalX".toByteArray())
            assertFalse(sha256Hex(a) == sha256Hex(b))
        } finally {
            a.delete()
            b.delete()
        }
    }
}
