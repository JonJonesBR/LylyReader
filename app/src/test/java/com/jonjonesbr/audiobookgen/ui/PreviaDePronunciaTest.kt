package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.EscopoPronuncia
import com.jonjonesbr.audiobookgen.domain.PronunciationDictionary
import com.jonjonesbr.audiobookgen.domain.PronunciationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviaDePronunciaTest {
    @Test
    fun revisaoSimulaRemocaoPrioridadeDoLivroERascunhoSemSalvar() {
        val global = PronunciationDictionary.EMPTY.with(PronunciationEntry("Ana", "Âna"))
        val livro = PronunciationDictionary.EMPTY.with(PronunciationEntry("Ana", "Aná"))
        fun ouvir(falada: String, escopo: EscopoPronuncia) =
            previaDaRevisao("Ana veio.", PronunciationEntry("Ana", falada), escopo, global, livro)
        assertEquals("Âna veio.", ouvir("", EscopoPronuncia.LIVRO))
        assertEquals("Aná veio.", ouvir("Anna", EscopoPronuncia.TODOS))
        assertEquals("Anna veio.", ouvir("Anna", EscopoPronuncia.LIVRO))
        assertEquals("Aná", livro.apply("Ana"))
    }

    @Test
    fun usaOcorrenciaMarcadaOuPrimeiraPalavraInteira() {
        val texto = "Anabela veio. Bela chegou! A Dra. Bela saiu?"
        assertEquals("Bela chegou!", fraseDaPronuncia(texto, "Bela"))
        assertEquals("A Dra. Bela saiu?", fraseDaPronuncia(texto, "Bela", texto.lastIndexOf(" Bela")))
        assertNull(fraseDaPronuncia(texto, "chegou! A"))
        assertNull(fraseDaPronuncia("Bela", "Bela"))
    }

    @Test
    fun fraseLongaMantemOTrechoSelecionado() {
        val texto = "O caminho era longo, ".repeat(40) + "mas Ana chegou."
        val previa = requireNotNull(fraseDaPronuncia(texto, "Ana", texto.indexOf("Ana")))
        assertTrue(previa.endsWith("mas Ana chegou."))
        assertTrue(previa.length <= 300)
    }

    @Test
    fun ouveRascunhoComOutrasRegrasSemSalvarNemReaplicar() {
        val salvo = PronunciationDictionary(
            listOf(PronunciationEntry("Bela", "Béla"), PronunciationEntry("Ana", "Âna"))
        )
        val frase = "Bela, Ana e BELA."
        assertEquals("Ana, Âna e Ana.", previaNaFrase(frase, "Bela", "Ana", salvo))
        assertEquals("Béla, Âna e Béla.", salvo.apply(frase))
        assertNull(previaNaFrase(frase, "Bel", "Bél", salvo))
        assertNull(previaNaFrase(frase, "", "Bél", salvo))
    }
}
