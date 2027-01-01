package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KittenVozesNpzTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test fun carregarEstiloDecodificaNpy2DLittleEndian() {
        val linhas = 3
        val dim = 256
        val esperado = FloatArray(linhas * dim) { it * 0.5f }
        val npz = criarNpz(mapOf("juliana.npy" to criarNpyV1(esperado, linhas, dim)))

        val (dados, nLinhas) = KittenVozesNpz.carregarEstilo(npz, "juliana")
        assertEquals(linhas, nLinhas)
        assertEquals(linhas * dim, dados.size)

        val linha1 = KittenVozesNpz.extrairLinha(dados, 1, dim)
        assertEquals(dim, linha1.size)
        assertArrayEquals(esperado.copyOfRange(dim, 2 * dim), linha1, 1e-6f)

        val reutilizado = FloatArray(dim)
        KittenVozesNpz.copiarLinha(dados, 2, reutilizado)
        assertArrayEquals(esperado.copyOfRange(2 * dim, 3 * dim), reutilizado, 1e-6f)
    }

    @Test(expected = IllegalStateException::class)
    fun carregarEstiloFalhaParaVozInexistente() {
        val npz = criarNpz(mapOf("juliana.npy" to criarNpyV1(FloatArray(256), 1, 256)))
        KittenVozesNpz.carregarEstilo(npz, "inexistente")
    }

    private fun criarNpz(entradas: Map<String, ByteArray>): File {
        val arquivo = temp.newFile("voices_pt.npz")
        ZipOutputStream(arquivo.outputStream()).use { zip ->
            for ((nome, bytes) in entradas) {
                zip.putNextEntry(ZipEntry(nome))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return arquivo
    }

    private fun criarNpyV1(dados: FloatArray, linhas: Int, colunas: Int): ByteArray {
        val dict = "{'descr': '<f4', 'fortran_order': False, 'shape': ($linhas, $colunas), }"
        val brutoLen = 10 + dict.length + 1
        val pad = (16 - (brutoLen % 16)) % 16
        val header = dict + " ".repeat(pad) + "\n"
        val headerBytes = header.toByteArray(Charsets.US_ASCII)

        val out = ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(),
                'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(),
            )
        )
        out.write(1) // v1.0
        out.write(0)
        val lenBuf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(headerBytes.size.toShort())
        out.write(lenBuf.array())
        out.write(headerBytes)
        val dataBuf = ByteBuffer.allocate(dados.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        dados.forEach { dataBuf.putFloat(it) }
        out.write(dataBuf.array())
        return out.toByteArray()
    }
}
