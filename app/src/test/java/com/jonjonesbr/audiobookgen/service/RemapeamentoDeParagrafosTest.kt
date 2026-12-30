package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemapeamentoDeParagrafosTest {

    @Test
    fun remapearIndiceUsaOMesmoTextoMaisProximoOuAProporcao() {
        assertEquals(3, remapearIndice(listOf("a", "b", "c"), listOf("x", "a", "y", "b", "c"), 1))
        assertEquals(2, remapearIndice(listOf("b", "z", "b"), listOf("b", "q", "b"), 2))
        // Parágrafo alterado: mesma proporção do livro (5/10 → 10/20).
        val antigos = (0 until 10).map { "p$it" }
        val novos = (0 until 20).map { "n$it" }
        assertEquals(10, remapearIndice(antigos, novos, 5))
        assertEquals(-1, remapearIndice(antigos, novos, -1))
        assertEquals(-1, remapearIndice(antigos, emptyList(), 5))
    }

    @Test
    fun remapearIndiceReencontraOParagrafoQueALimpezaSoRetocou() {
        // Limpeza tirou um parágrafo-lixo e corrigiu espaços: acha pelo texto normalizado, não pela proporção.
        val limpo = listOf("Podemos continuar?", "Ele apontou para a bagunça.", "Voltei à consciência.", "Espera.")
        val bruto = listOf(
            "12", "Podemos  continuar?", "Ele apontou para a  bagunça.", "Voltei à consciência.", "Espera."
        )
        assertEquals(2, remapearIndice(limpo, bruto, 1))
        // Volta do bruto para o limpo: a âncora (texto que play() começou a ler) acerta mesmo se o bruto errou.
        assertEquals(1, remapearIndice(bruto, limpo, 3, ancora = "Ele apontou para a bagunça."))
    }

    @Test
    fun mesmoTextoAceitaOMesmoObjetoOuOsMesmosTextos() {
        val antigos = paragrafos("a", "b")
        assertTrue(mesmoTexto(antigos, antigos))
        assertTrue(mesmoTexto(antigos, paragrafos("a", "b")))
    }

    @Test
    fun mesmoTextoRecusaTextoDiferenteOuOutraQuantidadeOuOrdem() {
        val antigos = paragrafos("a", "b")
        assertFalse(mesmoTexto(antigos, paragrafos("a", "c")))
        assertFalse(mesmoTexto(antigos, paragrafos("a")))
        assertFalse(mesmoTexto(antigos, paragrafos("b", "a")))
    }

    @Test
    fun textosDosParagrafosExpoemOTextoDeCadaParagrafo() {
        val textos = TextosDosParagrafos(paragrafos("x", "y"))
        assertEquals(2, textos.size)
        assertEquals("y", textos[1])
    }

    private fun paragrafos(vararg textos: String): List<Paragrafo> = textos.map { Paragrafo(it, 0, 0) }
}
