package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ChunkDataWavTest {

    @get:Rule val pasta = TemporaryFolder()

    private fun chunk(id: String, tamanho: Int, corpo: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + corpo.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(id.toByteArray(Charsets.US_ASCII)).putInt(tamanho).put(corpo).array()

    private fun wav(vararg chunks: ByteArray): java.io.File {
        val saida = ByteArrayOutputStream()
        saida.write("RIFF".toByteArray(Charsets.US_ASCII))
        saida.write(ByteArray(4))
        saida.write("WAVE".toByteArray(Charsets.US_ASCII))
        chunks.forEach { saida.write(it) }
        return pasta.newFile().apply { writeBytes(saida.toByteArray()) }
    }

    @Test fun `acha o data depois de chunks extras`() {
        val arquivo = wav(
            chunk("fmt ", 4, ByteArray(4)), chunk("LIST", 3, ByteArray(4)), chunk("data", 2, ByteArray(2))
        )
        assertEquals(WavDataChunk(12L + 12 + 12 + 8, 2L), ChunkDataWav.localizar(arquivo))
    }

    @Test fun `tamanho negativo num chunk nao trava a leitura`() {
        // -8 lido com sinal fazia o offset voltar ao mesmo chunk para sempre.
        val arquivo = wav(chunk("LIST", -8), chunk("data", 2, ByteArray(2)))
        assertNull(ChunkDataWav.localizar(arquivo))
    }

    @Test fun `tamanho do data acima de 2 GB e lido sem sinal`() {
        val arquivo = wav(chunk("data", -1, ByteArray(4)))
        assertEquals(WavDataChunk(20L, 0xFFFFFFFFL), ChunkDataWav.localizar(arquivo))
    }

    @Test fun `arquivo que nao e WAV devolve nulo`() {
        val arquivo = pasta.newFile().apply { writeBytes("nao e um wav, so texto".toByteArray()) }
        assertNull(ChunkDataWav.localizar(arquivo))
    }
}
