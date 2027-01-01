package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavPcmMonoTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test fun `preserva PCM16 nativo inclusive extremos e nao acrescenta silencio final`() {
        val arquivo = pasta.newFile()
        val pcm = byteArrayOf(0, -128, -1, 127, -1, -1, 1, 0)
        assertEquals(4, escreverWavSupertonic(1, 44100, arquivo) { pcm })
        val wav = arquivo.readBytes()
        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(wav.size - 8, header.getInt(4))
        assertEquals(44100, header.getInt(24))
        assertEquals(88200, header.getInt(28))
        assertEquals(pcm.size, header.getInt(40))
    }

    @Test fun `conta amostras e insere cem milissegundos apenas entre trechos`() {
        val arquivo = pasta.newFile()
        val trecho = byteArrayOf(1, 2)
        assertEquals(4412, escreverWavSupertonic(2, 44100, arquivo) { trecho })
        val wav = arquivo.readBytes()
        val dados = wav.copyOfRange(44, wav.size)
        assertArrayEquals(trecho + ByteArray(8820) + trecho, dados)
        assertEquals(4412f / 44100, dados.segundosPcm16(44100), 0f)
    }

    @Test fun picoGlobalEPausasPreservamCadaAmostraEntreBlocos() {
        val arquivo = pasta.newFile()
        val taxa = 22050
        val partes = listOf(FloatArray(40001) { (it % 11 - 5) / 5f }, floatArrayOf(-1.7f, 2f), floatArrayOf(0.1f))
        val junto = ParadeeTokens.juntarComPausa(partes, List(partes.size) { 150 }, taxa)
        val esperado = ByteBuffer.allocate(junto.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in junto) esperado.putShort(((s * (0.99f / 2f)).coerceIn(-1f, 1f) * 32767).toInt().toShort())
        escreverComLimiteDePico(partes, taxa, arquivo, 150, 0.99f)
        assertArrayEquals(cabecalhoPcmMono(taxa, esperado.capacity()) + esperado.array(), arquivo.readBytes())
    }

    @Test fun pausaSoDepoisDaPontuacaoOriginal() {
        val arquivo = pasta.newFile()
        val partes = listOf("a menina", "voltou.”", "Depois saiu.")
        val amostras = escreverWavSupertonic(
            partes.size, 100, arquivo, pausarApos = { TrechosSupertonic.terminaComPausa(partes[it]) }
        ) { byteArrayOf(it.toByte(), 1) }
        val pcm = byteArrayOf(0, 1, 1, 1) + ByteArray(20) + byteArrayOf(2, 1)
        assertEquals(13, amostras)
        assertArrayEquals(cabecalhoPcmMono(100, pcm.size) + pcm, arquivo.readBytes())
    }

    @Test fun `segundos de fala descontam as bordas e audio mudo nao tem fala`() {
        // A 1 kHz: 200 ms de silêncio, 1000 ms de tom e 300 ms de silêncio
        val tom = ByteBuffer.allocate(2 * 1000).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(1000) { putShort(8000.toShort()) }
        }.array()
        val audio = ByteArray(2 * 200) + tom + ByteArray(2 * 300)
        assertEquals(1f, audio.segundosDeFalaPcm16(1000), 0.02f)
        assertEquals(0f, ByteArray(2 * 2000).segundosDeFalaPcm16(1000), 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejeita amostra incompleta`() {
        escreverWavSupertonic(1, 44100, pasta.newFile()) { byteArrayOf(1) }
    }

    @Test fun `grava antes de pedir o proximo trecho mesmo reutilizando o buffer`() {
        val arquivo = pasta.newFile()
        val pcm = ByteArray(2)
        val erro = publicarWavSupertonic(arquivo) { temp ->
            escreverWavSupertonic(100, 100, temp) { i ->
                if (i > 0) assertEquals(44L + 2 * i + 20 * (i - 1), temp.length())
                pcm[0] = i.toByte()
                pcm
            }
            null
        }
        assertEquals(null, erro)
        val wav = arquivo.readBytes()
        val esperado = ByteArray(100 * 2 + 99 * 20)
        repeat(100) { esperado[it * 22] = it.toByte() }
        assertArrayEquals(cabecalhoPcmMono(100, esperado.size) + esperado, wav)
    }

    @Test fun `falha no meio preserva o destino e descarta o temporario`() {
        val arquivo = pasta.newFile()
        arquivo.writeText("anterior")
        val erro = publicarWavSupertonic(arquivo) { temp ->
            temp.writeText("parcial")
            "falha"
        }
        assertEquals("falha", erro)
        assertEquals("anterior", arquivo.readText())
        assertEquals(listOf(arquivo), pasta.root.listFiles()?.toList())
    }

    @Test fun `diagnostico direto em PCM coincide com o normalizado`() {
        val pcm = ByteArray(2000)
        for (i in 200 until 800) pcm[2 * i + 1] = -128
        val floats = FloatArray(1000) { if (it in 200 until 800) -1f else 0f }
        assertEquals(AnaliseDeBorda.analisar(floats, 1000), AnaliseDeBorda.analisar(pcm, 1000))
    }

    @Test fun `escreverWav16BitMonoEmBlocos gera wav identico ao vetor inteiro`() {
        val taxa = 24_000
        val amostras = FloatArray(40_005) { ((it % 29) - 14) / 14f }
        val direto = pasta.newFile("direto.wav")
        val emBlocos = pasta.newFile("blocos.wav")
        escreverWav16BitMono(amostras, taxa, direto)
        escreverWav16BitMonoEmBlocos(amostras.size, taxa, emBlocos) { destino, offset, n ->
            amostras.copyInto(destino, 0, offset, offset + n)
        }
        assertArrayEquals(direto.readBytes(), emBlocos.readBytes())
    }

    @Test fun `gravarTrechosWav em trecho unico e varios trechos preserva saida e sinaliza vazio`() {
        val unico = pasta.newFile("unico.wav")
        val esperadoUnico = pasta.newFile("esperado_unico.wav")
        val pcm = floatArrayOf(-0.5f, 0f, 0.5f)
        escreverWav16BitMono(pcm, 24_000, esperadoUnico)
        assertEquals(null, gravarTrechosWav(unico, 24_000, 100, 1) { pcm })
        assertArrayEquals(esperadoUnico.readBytes(), unico.readBytes())
        assertEquals(0, gravarTrechosWav(pasta.newFile("vazio.wav"), 24_000, 100, 1) { FloatArray(0) })
    }
}
