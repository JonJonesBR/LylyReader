package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class NativeCrashDetectorTest {

    @Test
    fun `lerPrefixoTrace devolve texto inteiro quando cabe no limite`() {
        val entrada = ByteArrayInputStream("pilha curta".toByteArray(Charsets.UTF_8))
        assertEquals("pilha curta", NativeCrashDetector.lerPrefixoTrace(entrada, limiteChars = 100))
    }

    @Test
    fun `lerPrefixoTrace para de ler ao atingir o limite sem consumir o restante do stream`() {
        val limite = 32
        val tamanhoTotal = 200_000
        var bytesLidos = 0
        val streamInfinito = object : InputStream() {
            var pos = 0
            override fun read(): Int = if (pos >= tamanhoTotal) -1 else {
                pos++
                bytesLidos++
                'a'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= tamanhoTotal) return -1
                val disponivel = minOf(len, tamanhoTotal - pos)
                for (i in 0 until disponivel) b[off + i] = 'a'.code.toByte()
                pos += disponivel
                bytesLidos += disponivel
                return disponivel
            }
        }

        val prefixo = NativeCrashDetector.lerPrefixoTrace(streamInfinito, limiteChars = limite)
        assertEquals(limite, prefixo.length)
        assertEquals("a".repeat(limite), prefixo)
        // InputStreamReader usa buffer interno de até 8 KiB, muito menor que 200 KB.
        assertTrue("Leu bytes demais: $bytesLidos", bytesLidos < 16_384)
    }

    @Test
    fun `lerPrefixoTrace devolve vazio para limite zero ou stream vazio`() {
        val vazio = ByteArrayInputStream(ByteArray(0))
        assertEquals("", NativeCrashDetector.lerPrefixoTrace(vazio, limiteChars = 10))
        val comDados = ByteArrayInputStream("abc".toByteArray(Charsets.UTF_8))
        assertEquals("", NativeCrashDetector.lerPrefixoTrace(comDados, limiteChars = 0))
    }
}
