package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RetomadaDoPlayerTest {

    private val ultimo = UltimoAudiobook(caminho = "/files/livro.mp3", nome = "Livro")

    @Test
    fun semUltimoNaoRetoma() {
        assertNull(decidirRetomada(null, existe = true, permitido = true, posicaoMs = 1_000L))
    }

    @Test
    fun arquivoApagadoNaoRetoma() {
        assertNull(decidirRetomada(ultimo, existe = false, permitido = true, posicaoMs = 1_000L))
    }

    @Test
    fun caminhoNaoPermitidoNaoRetoma() {
        assertNull(decidirRetomada(ultimo, existe = true, permitido = false, posicaoMs = 1_000L))
    }

    @Test
    fun retomaNaPosicaoSalva() {
        val retomada = decidirRetomada(ultimo, existe = true, permitido = true, posicaoMs = 754_000L)
        assertEquals(Retomada("/files/livro.mp3", "Livro", 754_000L), retomada)
    }

    @Test
    fun posicaoNegativaViraZero() {
        val retomada = decidirRetomada(ultimo, existe = true, permitido = true, posicaoMs = -5L)
        assertEquals(0L, retomada?.posicaoMs)
    }
}
