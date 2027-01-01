package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class AcabamentoAudioTest {

    private val taxa = 1_000 // 1 amostra por ms: fica fácil contar as margens

    private fun silencio(ms: Int) = ShortArray(ms)
    private fun fala(ms: Int, amplitude: Int) =
        ShortArray(ms) { i -> (if (i % 2 == 0) amplitude else -amplitude).toShort() }
    private fun rms(a: ShortArray) = sqrt(a.sumOf { it.toDouble() * it } / a.size)

    @Test fun `apara o silencio das bordas mantendo a folga`() {
        val audio = silencio(500) + fala(200, 5_000) + silencio(700)
        val aparado = AcabamentoAudio.aparar(audio, canais = 1, taxa = taxa)
        // 60 ms antes da fala + 200 ms de fala + 80 ms depois.
        assertEquals(340, aparado.size)
        assertEquals(0, aparado.first().toInt())
        assertEquals(0, aparado.last().toInt())
    }

    @Test fun `corte no meio do som ganha rampa nas bordas`() {
        // Ruído baixo (abaixo do limiar) nas bordas: o corte cai nele e não pode começar nem acabar de repente.
        val audio = fala(500, 100) + fala(200, 5_000) + fala(500, 100)
        val aparado = AcabamentoAudio.aparar(audio, canais = 1, taxa = taxa)
        assertEquals(340, aparado.size)
        assertEquals(0, aparado.first().toInt())
        assertEquals(0, aparado.last().toInt())
        // A rampa de 5 ms sobe aos poucos e depois o áudio segue intacto.
        assertTrue(abs(aparado[2].toInt()) < 100)
        assertEquals(100, abs(aparado[10].toInt()))
        assertEquals(5_000, abs(aparado[60].toInt()))
    }

    @Test fun `audio so de silencio fica como esta`() {
        val audio = silencio(300)
        assertArrayEquals(audio, AcabamentoAudio.aparar(audio, canais = 1, taxa = taxa))
    }

    @Test fun `estereo corta em fronteira de quadro`() {
        val audio = silencio(401) + fala(100, 5_000) + silencio(401)
        val aparado = AcabamentoAudio.aparar(audio, canais = 2, taxa = taxa)
        assertEquals(0, aparado.size % 2)
    }

    @Test fun `rampas estereo respeitam o deslocamento do corte nos dois canais`() {
        val fundo = ShortArray(600) { if (it % 2 == 0) 100 else -50 }
        val audio = fundo + fala(200, 5_000) + fundo
        val aparado = AcabamentoAudio.aparar(audio, canais = 2, taxa = taxa)
        assertEquals(480, aparado.size)
        assertArrayEquals(shortArrayOf(0, 0, 20, -10), aparado.copyOfRange(0, 4))
        assertArrayEquals(shortArrayOf(20, -10, 0, 0), aparado.copyOfRange(476, 480))
        assertArrayEquals(fala(200, 5_000), aparado.copyOfRange(120, 320))
    }

    @Test fun `volume baixo sobe ate perto do alvo`() {
        val baixo = fala(1_000, 1_000)
        val ajustado = AcabamentoAudio.igualarVolume(baixo)
        assertTrue(rms(ajustado) > 2_900)
    }

    @Test fun `volume alto desce e o pico nunca estoura`() {
        val alto = fala(1_000, 20_000)
        val ajustado = AcabamentoAudio.igualarVolume(alto)
        assertTrue(rms(ajustado) < rms(alto))
        assertTrue(ajustado.all { abs(it.toInt()) <= 31_000 })
    }

    @Test fun `pico alto limita o ganho`() {
        // Volume médio baixo, mas com um pico: o ganho para antes de estourar.
        val audio = fala(1_000, 500) + fala(10, 30_000)
        val ajustado = AcabamentoAudio.igualarVolume(audio)
        assertTrue(ajustado.all { abs(it.toInt()) <= 31_000 })
    }

    @Test fun `silencio total nao muda`() {
        val audio = silencio(100)
        assertArrayEquals(audio, AcabamentoAudio.igualarVolume(audio))
    }

    @Test fun `primeiro trecho da voz vai direto ao alvo`() {
        val alvo = ContrasteDeVolume.emDb(3_300.0)
        assertEquals(alvo, ContrasteDeVolume.alvoComContraste(-10.0, null), 1e-9)
    }

    @Test fun `trecho mais alto que a referencia fica um pouco acima do alvo`() {
        val alvo = ContrasteDeVolume.emDb(3_300.0)
        // 4 dB acima do volume típico da voz: mantém metade (2 dB).
        assertEquals(alvo + 2.0, ContrasteDeVolume.alvoComContraste(-16.0, -20.0), 1e-9)
        // Sussurro 6 dB abaixo: mantém 3 dB abaixo.
        assertEquals(alvo - 3.0, ContrasteDeVolume.alvoComContraste(-26.0, -20.0), 1e-9)
    }

    @Test fun `contraste tem limite para nao virar salto de volume`() {
        val alvo = ContrasteDeVolume.emDb(3_300.0)
        assertEquals(alvo + 4.0, ContrasteDeVolume.alvoComContraste(0.0, -30.0), 1e-9)
        assertEquals(alvo - 4.0, ContrasteDeVolume.alvoComContraste(-60.0, -20.0), 1e-9)
    }

    @Test fun `referencia acompanha a voz aos poucos`() {
        assertEquals(-20.0, ContrasteDeVolume.novaReferencia(null, -20.0), 1e-9)
        assertEquals(-19.0, ContrasteDeVolume.novaReferencia(-20.0, -15.0), 1e-9)
        // Trecho muito fora da curva conta só até 12 dB de distância.
        assertEquals(-20.0 + 0.2 * 12.0, ContrasteDeVolume.novaReferencia(-20.0, 10.0), 1e-9)
    }

    @Test fun `conversao de dB ida e volta`() {
        assertEquals(3_300.0, ContrasteDeVolume.deDb(ContrasteDeVolume.emDb(3_300.0)), 1e-6)
    }

    @Test fun `alvo mais alto deixa o trecho mais alto`() {
        val audio = fala(1_000, 2_000)
        val normal = AcabamentoAudio.igualarVolume(audio)
        val alvoEnfatico = ContrasteDeVolume.deDb(ContrasteDeVolume.emDb(3_300.0) + 3.0)
        val enfatico = AcabamentoAudio.igualarVolume(audio, alvoEnfatico)
        assertTrue(rms(enfatico) > rms(normal) * 1.3)
    }

    @Test fun `acabamento grava apenas as amostras mantidas em little endian`() {
        val arquivo = File.createTempFile("acabamento", ".wav")
        try {
            val audio = silencio(500) + fala(200, 500) + silencio(700)
            val dados = ByteBuffer.allocate(audio.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            dados.asShortBuffer().put(audio)
            arquivo.writeBytes(cabecalhoPcmMono(taxa, dados.capacity()) + dados.array())

            AcabamentoAudio.aplicar(arquivo, AcabamentoAudio.Modo.COMPLETO, "teste-corte")

            val esperado = silencio(60) + fala(200, 1_500) + silencio(80)
            val pcm = ByteBuffer.allocate(esperado.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.asShortBuffer().put(esperado)
            assertArrayEquals(cabecalhoPcmMono(taxa, pcm.capacity()) + pcm.array(), arquivo.readBytes())
        } finally {
            arquivo.delete()
        }
    }

    @Test fun corteEVolumeMantemTodasAsAmostrasEntreBlocos() {
        val arquivo = File.createTempFile("acabamento-longo", ".wav")
        val audio = silencio(601) + ShortArray(100_003) { (it % 10_000 - 5_000).toShort() } + silencio(403)
        fun wav(amostras: ShortArray): ByteArray {
            val pcm = ByteBuffer.allocate(amostras.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.asShortBuffer().put(amostras)
            return cabecalhoPcmMono(taxa, pcm.capacity()) + pcm.array()
        }
        try {
            arquivo.writeBytes(wav(audio))
            AcabamentoAudio.aplicar(arquivo, AcabamentoAudio.Modo.COMPLETO)
            val aparado = AcabamentoAudio.aparar(audio, canais = 1, taxa = taxa)
            assertArrayEquals(wav(AcabamentoAudio.igualarVolume(aparado)), arquivo.readBytes())
            arquivo.writeBytes(wav(audio))
            AcabamentoAudio.aplicar(arquivo, AcabamentoAudio.Modo.VOLUME)
            assertArrayEquals(wav(AcabamentoAudio.igualarVolume(audio)), arquivo.readBytes())
        } finally {
            arquivo.delete()
        }
    }

    @Test fun `aplicarPara grava direto no destino sem alterar origem`() {
        val origem = File.createTempFile("acab-orig", ".wav")
        val destino = File.createTempFile("acab-dest", ".wav")
        try {
            val audio = silencio(500) + fala(200, 500) + silencio(700)
            val dados = ByteBuffer.allocate(audio.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            dados.asShortBuffer().put(audio)
            val bytesOriginais = cabecalhoPcmMono(taxa, dados.capacity()) + dados.array()
            origem.writeBytes(bytesOriginais)

            assertFalse(AcabamentoAudio.aplicarPara(origem, destino, AcabamentoAudio.Modo.NENHUM))
            assertTrue(AcabamentoAudio.aplicarPara(origem, destino, AcabamentoAudio.Modo.COMPLETO, "teste-corte"))

            val esperado = silencio(60) + fala(200, 1_500) + silencio(80)
            val pcm = ByteBuffer.allocate(esperado.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.asShortBuffer().put(esperado)
            assertArrayEquals(bytesOriginais, origem.readBytes())
            assertArrayEquals(cabecalhoPcmMono(taxa, pcm.capacity()) + pcm.array(), destino.readBytes())
        } finally {
            origem.delete()
            destino.delete()
        }
    }
}
