package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZonosNativeTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test
    fun textoVazioOuSoEspacosViraListaVazia() {
        assertTrue(trechosZonos("").isEmpty())
        assertTrue(trechosZonos("   \n  ").isEmpty())
    }

    @Test
    fun textoCurtoFicaNumTrechoSo() {
        assertEquals(listOf("Olá, mundo."), trechosZonos("Olá, mundo."))
    }

    @Test
    fun nenhumTrechoPassaDoLimiteESemPerdaDeTexto() {
        val texto = "a".repeat(1000)
        val trechos = trechosZonos(texto)
        assertTrue(trechos.all { it.length <= 480 })
        assertEquals(texto, trechos.joinToString(""))
    }

    @Test
    fun cortaEmFimDeFrase() {
        val texto = "A".repeat(200) + ". " + "B".repeat(400)
        val trechos = trechosZonos(texto)
        assertEquals("A".repeat(200) + ".", trechos[0])
        assertEquals("B".repeat(400), trechos[1])
    }

    @Test
    fun fimDeFraseLevaAsAspasASeguirem() {
        val texto = "A".repeat(150) + ".\" " + "B".repeat(400)
        val trechos = trechosZonos(texto)
        assertEquals("A".repeat(150) + ".\"", trechos[0])
    }

    @Test
    fun semFimDeFraseCortaEmVirgula() {
        val texto = "A".repeat(150) + ", " + "B".repeat(400)
        val trechos = trechosZonos(texto)
        assertEquals("A".repeat(150) + ",", trechos[0])
    }

    @Test
    fun semPontuacaoCortaEmEspaco() {
        val texto = "ab ".repeat(300)
        val trechos = trechosZonos(texto)
        assertTrue(trechos.all { it.length <= 480 })
        val palavras = trechos.joinToString(" ").split(' ').filter { it.isNotEmpty() }
        assertEquals(300, palavras.size)
        assertTrue(palavras.all { it == "ab" })
    }

    @Test
    fun naoSeparaParSubstituto() {
        val texto = "a".repeat(479) + "\uD83D\uDE00" + "b".repeat(100)
        val trechos = trechosZonos(texto)
        assertEquals("a".repeat(479), trechos[0])
        assertTrue(trechos[1].startsWith("\uD83D\uDE00"))
    }

    @Test
    fun trechosPreservamTodasAsPalavrasEPontuacao() {
        val texto = (1..80).joinToString(" ") { "Frase número $it, com vírgula; e ponto." }
        val trechos = trechosZonos(texto)
        assertTrue(trechos.all { it.length <= 480 })
        assertEquals(
            texto.filterNot { it.isWhitespace() },
            trechos.joinToString("").filterNot { it.isWhitespace() },
        )
    }

    @Test
    fun umAudioVoltaComoEstaEVariosGanhamSilencio() {
        val unico = FloatArray(10) { 1f }
        assertSame(unico, juntarTrechosZonos(listOf(unico)))
        assertEquals(0, juntarTrechosZonos(emptyList()).size)

        val saida = juntarTrechosZonos(listOf(FloatArray(10) { 1f }, FloatArray(10) { 2f }))
        // 150 ms a 44.100 Hz são 6.615 amostras de silêncio entre os dois trechos.
        assertEquals(10 + 6615 + 10, saida.size)
        assertEquals(0f, saida[10], 0f)
        assertEquals(0f, saida[6624], 0f)
        assertEquals(2f, saida[6625], 0f)
    }

    @Test
    fun memoriaServeAPartirDeSeisGigas() {
        assertTrue(memoriaServe("MemTotal:        5775112 kB\nMemFree:  100 kB"))
        assertTrue(memoriaServe("MemTotal: 5000000 kB"))
        assertFalse(memoriaServe("MemTotal: 4999999 kB"))
        assertFalse(memoriaServe("MemTotal: 4000000 kB"))
        assertFalse(memoriaServe("MemFree: 9000000 kB"))
        assertFalse(memoriaServe(""))
    }

    @Test
    fun gravarTrechosZonosEmFluxoGeraWavIdenticoAoJuntarTrechos() {
        val p1 = FloatArray(120) { (it % 15 - 7) / 10f }
        val p2 = FloatArray(90) { (it % 9 - 4) / 8f }
        val esperado = pasta.newFile("esperado.wav")
        val fluxo = pasta.newFile("fluxo.wav")
        escreverWav16BitMono(juntarTrechosZonos(listOf(p1, p2)), ZonosVozes.SAMPLE_RATE, esperado)
        assertTrue(gravarTrechosZonos(listOf("um", "dois"), fluxo) { if (it == "um") p1 else p2 })
        assertArrayEquals(esperado.readBytes(), fluxo.readBytes())

        val unico = pasta.newFile("unico.wav")
        val esperadoUnico = pasta.newFile("esperado_unico.wav")
        escreverWav16BitMono(p1, ZonosVozes.SAMPLE_RATE, esperadoUnico)
        assertTrue(gravarTrechosZonos(listOf("um"), unico) { p1 })
        assertArrayEquals(esperadoUnico.readBytes(), unico.readBytes())

        val vazio = java.io.File(pasta.root, "vazio.wav")
        assertFalse(gravarTrechosZonos(listOf("um", "dois"), vazio) { FloatArray(0) })
        assertFalse(vazio.exists())
    }

    @Test
    fun gravarTrechosZonosNaoInsereSilencioAntesDoPrimeiroTrechoValidoELimpaEmErro() {
        val p2 = FloatArray(80) { (it % 7 - 3) / 10f }
        val esperado = pasta.newFile("so_segundo.wav")
        val fluxo = pasta.newFile("primeiro_vazio.wav")
        escreverWav16BitMono(p2, ZonosVozes.SAMPLE_RATE, esperado)
        assertTrue(gravarTrechosZonos(listOf("vazio", "valido"), fluxo) { if (it == "valido") p2 else FloatArray(0) })
        assertArrayEquals(esperado.readBytes(), fluxo.readBytes())

        val parcial = java.io.File(pasta.root, "erro_zonos.wav")
        val erro = runCatching {
            gravarTrechosZonos(listOf("um", "dois"), parcial) {
                if (it == "um") p2 else error("falha simulada")
            }
        }
        assertTrue(erro.isFailure)
        assertFalse(parcial.exists())
    }

    @Test
    fun gravarTrechosWavApagaArquivoParcialEmFalhaOuExcecao() {
        val falhaNoSegundo = java.io.File(pasta.root, "falha_segundo.wav")
        val idx = gravarTrechosWav(falhaNoSegundo, 24_000, 100, 2) { i ->
            if (i == 0) FloatArray(60) { 0.1f } else null
        }
        assertEquals(1, idx)
        assertFalse(falhaNoSegundo.exists())

        val excecao = java.io.File(pasta.root, "excecao.wav")
        val res = runCatching {
            gravarTrechosWav(excecao, 24_000, 100, 2) { i ->
                if (i == 0) FloatArray(60) { 0.1f } else error("boom")
            }
        }
        assertTrue(res.isFailure)
        assertFalse(excecao.exists())
    }
}
