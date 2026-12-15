package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A voz Helena (Piper) não abria: o tokens.txt do pacote tem símbolos de dois caracteres ("aɪ 161"), e o
 * sherpa-onnx encerra o processo nativo ao lê-los. Estas linhas saem; as outras ficam com os mesmos ids.
 */
class TokensVitsTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val helena = listOf(
        "_ 0", "^ 1", "  3", "a 14", "ɝ 159", "ʷ 160", "aɪ 161", "aʊ 162", "ɔɪ 163", "eɪ 164", "oʊ 165"
    )
    private val aceitas = listOf("_ 0", "^ 1", "  3", "a 14", "ɝ 159", "ʷ 160")

    @Test
    fun `tira so os simbolos de mais de um caractere e mantem os ids`() {
        assertEquals(aceitas, TokensVits.linhasAceitas(helena))
    }

    @Test
    fun `pacote ja instalado no aparelho e corrigido no lugar`() {
        val arquivo = pasta.newFile("tokens.txt").apply { writeText(helena.joinToString("\n", postfix = "\n")) }

        assertEquals(5, TokensVits.corrigir(arquivo))
        assertEquals(aceitas, arquivo.readLines())
        assertEquals("a segunda vez não há o que mudar", 0, TokensVits.corrigir(arquivo))
    }

    @Test
    fun `arquivo das outras vozes fica intocado`() {
        val original = "_ 0\n^ 1\n  3\na 14"
        val arquivo = pasta.newFile("tokens.txt").apply { writeText(original) }

        assertEquals(0, TokensVits.corrigir(arquivo))
        assertEquals(original, arquivo.readText())
    }

    @Test
    fun `sem arquivo nao ha o que corrigir`() {
        assertEquals(0, TokensVits.corrigir(pasta.root.resolve("nao-existe.txt")))
    }
}
