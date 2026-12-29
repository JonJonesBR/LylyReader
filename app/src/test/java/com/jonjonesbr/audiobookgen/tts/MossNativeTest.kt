package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MossNativeTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test
    fun `atualiza recursos do apk de tamanho igual sem substituir pesos`() {
        val pesos = pasta.newFile("weights.data").apply { writeText("pesos") }
        val layout = pasta.newFile("layout.txt").apply { writeText("antigo") }
        val prompts = pasta.root.resolve("prompts.txt")
        atualizarRecursoMoss(layout, "atual!".toByteArray())
        atualizarRecursoMoss(prompts, "vozes".toByteArray())
        atualizarRecursoMoss(prompts, "vozes".toByteArray())
        assertEquals("atual!", layout.readText())
        assertEquals("vozes", prompts.readText())
        assertEquals("pesos", pesos.readText())
        assertEquals(3, pasta.root.listFiles()?.size)
    }

    @Test
    fun `separa na pausa e preserva todas as palavras do capitulo`() {
        val frase = "O menino caminhou devagar pela estrada para buscar o pão da manhã."
        val texto = List(15) { frase }.joinToString(" ")
        val trechos = trechosMoss(texto)
        assertTrue(trechos.all { it.endsWith('.') && it.length <= 150 })
        assertEquals(texto, trechos.joinToString(" "))
    }

    @Test
    fun `palavra longa nao perde caracteres nem divide pares substitutos`() {
        val texto = "a".repeat(149) + "🦉" + "b".repeat(300)
        val trechos = trechosMoss(texto)
        assertEquals(texto, trechos.joinToString(""))
        assertTrue(trechos.all { it.length <= 150 && !it.last().isHighSurrogate() })
        assertTrue(trechosMoss("   ").isEmpty())
    }

    @Test
    fun `juntarTrechosMoss preserva trecho unico sem copiar`() {
        val unico = floatArrayOf(0.5f, -0.5f, 0.25f)
        val saida = juntarTrechosMoss(listOf("Olá."), listOf(unico), sampleRate = 1000)
        assertSame(unico, saida)
        assertEquals(0, juntarTrechosMoss(emptyList(), emptyList(), sampleRate = 1000).size)
    }

    @Test
    fun `juntarTrechosMoss aplica pausa por pontuacao e rampa nas emendas internas`() {
        val a = FloatArray(20) { 1f }
        val b = FloatArray(20) { 1f }
        val c = FloatArray(20) { 1f }
        val d = FloatArray(20) { 1f }
        val trechos = listOf("Fim da frase.”", "Meio,", "Sem pausa", "Último.")
        val saida = juntarTrechosMoss(trechos, listOf(a, b, c, d), sampleRate = 1000)
        // 4 * 20 + 240 + 120 + 60 = 500 amostras
        assertEquals(500, saida.size)
        // Borda externa inicial e final ficam intactas.
        assertEquals(1f, saida[0], 1e-6f)
        assertEquals(1f, saida[saida.lastIndex], 1e-6f)
        // Fade-out de 4 amostras ao final do trecho 0 (índices 16..19: 3/4, 2/4, 1/4, 0).
        assertEquals(0.75f, saida[16], 1e-6f)
        assertEquals(0f, saida[19], 1e-6f)
        // Pausa de 240 amostras em silêncio entre trecho 0 e trecho 1.
        assertTrue((20 until 260).all { saida[it] == 0f })
        // Fade-in de 4 amostras no início do trecho 1 (índices 260..263: 0, 1/4, 2/4, 3/4).
        assertEquals(0f, saida[260], 1e-6f)
        assertEquals(0.25f, saida[261], 1e-6f)
        assertEquals(1f, saida[264], 1e-6f)
        // Pausa de 120 amostras após vírgula (trecho 1: 260..279, pausa: 280..399, trecho 2: 400..419).
        assertTrue((280 until 400).all { saida[it] == 0f })
        assertEquals(0.25f, saida[401], 1e-6f)
        // Pausa de 60 amostras sem pontuação (pausa: 420..479, trecho 3: 480..499).
        assertTrue((420 until 480).all { saida[it] == 0f })
        assertEquals(0.25f, saida[481], 1e-6f)
    }
}
