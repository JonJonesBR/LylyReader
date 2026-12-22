package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumoBibliotecaRegrasTest {

    private data class Livro(val duracaoMs: Long, val progressoPct: Int)

    private fun calcular(vararg livros: Livro, limite: Int = 95) =
        ResumoBibliotecaRegras.calcular(livros.toList(), { it.duracaoMs }, { it.progressoPct }, limite)

    @Test
    fun `biblioteca vazia zera tudo e nao mostra concluidos`() {
        val r = calcular()
        assertEquals(0, r.total)
        assertEquals(0L, r.duracaoMs)
        assertEquals(0, r.concluidos)
        assertFalse(r.mostrarConcluidos)
    }

    @Test
    fun `soma o total e a duracao de todos os audiobooks`() {
        val r = calcular(Livro(1_000L, 0), Livro(2_500L, 40), Livro(3_000L, 10))
        assertEquals(3, r.total)
        assertEquals(6_500L, r.duracaoMs)
    }

    @Test
    fun `concluido comeca exatamente no limite e nao antes`() {
        val r = calcular(Livro(1L, 94), Livro(1L, 95), Livro(1L, 100))
        assertEquals(2, r.concluidos)
        assertTrue(r.mostrarConcluidos)
    }

    @Test
    fun `em andamento nao conta como concluido`() {
        val r = calcular(Livro(1L, 1), Livro(1L, 50), Livro(1L, 0))
        assertEquals(0, r.concluidos)
        assertFalse(r.mostrarConcluidos)
    }

    @Test
    fun `o limite de concluido vem de quem chama`() {
        val r = calcular(Livro(1L, 80), Livro(1L, 90), limite = 80)
        assertEquals(2, r.concluidos)
    }

    private fun min(minutos: Long) = minutos * 60_000L

    private fun retomada(
        salva: PosicaoDoAudio?,
        viva: PosicaoDoAudio? = null,
        tocando: Boolean = false,
        inicios: List<Long> = emptyList()
    ) = RetomadaDoAudioRegras.calcular(salva, viva, tocando, inicios)

    @Test
    fun `dez de setenta minutos deixam uma hora restante`() {
        val r = retomada(PosicaoDoAudio(min(10), min(70)))
        assertEquals(1L, r.horas)
        assertEquals(0L, r.minutos)
        assertEquals(null, r.capitulo)
    }

    @Test
    fun `posicao ao vivo prevalece sobre a salva`() {
        val r = retomada(PosicaoDoAudio(min(10), min(70)), PosicaoDoAudio(min(40), min(70)))
        assertEquals(0L, r.horas)
        assertEquals(30L, r.minutos)
    }

    @Test
    fun `player ainda sem duracao usa a salva`() {
        val r = retomada(PosicaoDoAudio(min(10), min(70)), PosicaoDoAudio(0L, 0L))
        assertEquals(1L, r.horas)
    }

    @Test
    fun `arquivo concluido nao volta a mostrar a duracao inteira`() {
        val salva = PosicaoDoAudio(min(70), min(70))
        assertTrue(retomada(salva).concluido)
        assertTrue(retomada(salva, PosicaoDoAudio(0L, min(70))).concluido)
        assertFalse(retomada(salva, PosicaoDoAudio(0L, min(70)), tocando = true).concluido)
    }

    @Test
    fun `posicao alem do fim nao vira tempo negativo`() {
        val r = retomada(PosicaoDoAudio(min(80), min(70)))
        assertTrue(r.concluido)
        assertEquals(null, r.minutos)
    }

    @Test
    fun `sem duracao ou posicao omite o tempo`() {
        assertEquals(RetomadaDoAudio(), retomada(null))
        assertEquals(RetomadaDoAudio(), retomada(PosicaoDoAudio(min(1), 0L)))
        assertEquals(RetomadaDoAudio(), retomada(PosicaoDoAudio(-1L, min(70))))
    }

    @Test
    fun `capitulo vem dos inicios gravados`() {
        val r = retomada(PosicaoDoAudio(min(10), min(70)), inicios = listOf(0L, min(10), min(30)))
        assertEquals(2, r.capitulo)
        assertEquals(3, r.totalCapitulos)
    }

    @Test
    fun `zerou no fim so vale parado em zero com a salva completa`() {
        val completa = PosicaoDoAudio(min(70), min(70))
        val zero = PosicaoDoAudio(0L, min(70))
        assertTrue(RetomadaDoAudioRegras.zerouNoFim(completa, zero, tocando = false))
        assertFalse(RetomadaDoAudioRegras.zerouNoFim(completa, zero, tocando = true))
        assertFalse(RetomadaDoAudioRegras.zerouNoFim(completa, PosicaoDoAudio(min(1), min(70)), tocando = false))
        assertFalse(RetomadaDoAudioRegras.zerouNoFim(PosicaoDoAudio(min(10), min(70)), zero, tocando = false))
        assertFalse(RetomadaDoAudioRegras.zerouNoFim(null, zero, tocando = false))
    }
}
