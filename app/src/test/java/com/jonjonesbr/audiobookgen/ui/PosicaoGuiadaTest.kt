package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PontoDeNarracao
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.service.GuidedState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PosicaoGuiadaTest {
    private val livro = "livro.txt"
    private val texto = "Uma frase. Outra frase. Terceira frase."
    private val paragrafos = listOf(Paragrafo(texto, 0, 0))
    private val extraido = TextoExtraido(emptyList(), paragrafos, texto.length)
    private val marcas = listOf(0L to 0, 900L to texto.indexOf("Outra"), 1900L to texto.indexOf("Terceira"))

    private fun guiada(palavra: Int?) = mockk<GuidedPlayerManager> {
        every { caminhoArquivo } returns livro
        every { state } returns MutableStateFlow(GuidedState(0, isPlaying = false, isLoading = false))
        every { paragrafosDaNarracao } returns paragrafos
        every { caractereNarrado } returns palavra
        every { progressoDoNarrado } returns 0.9f
    }

    @Test
    fun palavraTemPrioridadeSobreProgressoMesmoEmPausa() = runBlocking {
        val ponto = guiada(texto.indexOf("Outra") + 1).posicaoGuiada(livro)
        assertEquals(900L, ponto?.tempoNoAudio("voz.mp3", extraido, marcas))
        val estimado = guiada(null).posicaoGuiada(livro)
        assertEquals(1900L, estimado?.tempoNoAudio("voz.mp3", extraido, marcas))
    }

    @Test
    fun repetirNaPausaUsaAPalavraMesmoNoPrimeiroParagrafo() {
        val manager = guiada(texto.indexOf("Outra") + 2)
        every { manager.estaPausado } returns true
        assertEquals(PontoDeNarracao(0, texto.indexOf("Outra")), manager.fraseParaRepetir(livro))
        assertNull(manager.fraseParaRepetir("outro.txt"))
    }

    @Test
    fun repetirSemPalavraUsaProgressoMasNaoReiniciaDurantePreparo() {
        val manager = guiada(null)
        val estado = MutableStateFlow(GuidedState(0, isPlaying = true, isLoading = false))
        every { manager.state } returns estado
        assertEquals(PontoDeNarracao(0, texto.indexOf("Terceira")), manager.fraseParaRepetir(livro))
        estado.value = GuidedState(0, isPlaying = false, isLoading = true)
        every { manager.estaPausado } returns false
        assertNull(manager.fraseParaRepetir(livro))
    }

    @Test
    fun outroLivroOuTextoAlteradoNaoUsaFraseDaGuiada() = runBlocking {
        val manager = guiada(null)
        assertNull(manager.posicaoGuiada("outro.txt"))
        val editado = extraido.copy(paragrafos = listOf(Paragrafo("Outro texto.", 0, 0)))
        assertNull(manager.posicaoGuiada(livro)?.tempoNoAudio("voz.mp3", editado, marcas))
    }
}
