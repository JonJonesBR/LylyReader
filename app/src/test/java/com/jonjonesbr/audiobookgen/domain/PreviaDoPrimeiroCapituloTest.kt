package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviaDoPrimeiroCapituloTest {

    /** Monta os parágrafos e os capítulos contíguos, como a extração entrega. */
    private fun livro(vararg partes: Pair<String, List<String>>): TextoExtraido {
        val paragrafos = mutableListOf<Paragrafo>()
        val capitulos = partes.mapIndexed { indice, (titulo, textos) ->
            val inicio = paragrafos.size
            textos.forEach { paragrafos.add(Paragrafo(it, 0, indice)) }
            Capitulo(titulo, inicio, maxOf(inicio, paragrafos.size - 1))
        }
        return TextoExtraido(capitulos, paragrafos, 0)
    }

    private fun previa(texto: TextoExtraido, incluidos: Set<Int> = emptySet()) =
        previaDoPrimeiroCapitulo(texto.paragrafos, texto.capitulos, incluidos)

    @Test
    fun `prefacio curto nao atravessa para o capitulo seguinte`() {
        val trecho = previa(livro("Prefácio" to listOf("INÍCIO do prefácio. FIM."), "Um" to listOf("Outro.")))!!

        assertEquals("INÍCIO do prefácio. FIM.", trecho.texto)
        assertEquals(0, trecho.capitulo)
        assertEquals("Prefácio", trecho.tituloDoCapitulo)
        assertFalse(trecho.avancou)
    }

    @Test
    fun `titulo sem corpo e paragrafos vazios avancam ao capitulo com conteudo`() {
        val trecho = previa(
            livro("Capítulo 1" to listOf("Capítulo 1", "  "), "Capítulo 2" to listOf("", "Capítulo 2", "Corpo."))
        )!!

        assertEquals("Corpo.", trecho.texto)
        assertEquals(1, trecho.capitulo)
        assertEquals(4, trecho.paragrafo)
        assertTrue(trecho.avancou)
    }

    @Test
    fun `titulo juntado conta como cabecalho`() {
        val trecho = previa(livro("Parte 1: Capítulo 1" to listOf("Parte 1", "Capítulo 1", "Corpo.")))!!

        assertEquals("Corpo.", trecho.texto)
    }

    @Test
    fun `livro so com cabecalhos usa o cabecalho`() {
        val trecho = previa(livro("Um" to listOf("Um"), "Dois" to listOf("Dois")))!!

        assertEquals("Um", trecho.texto)
        assertFalse(trecho.avancou)
    }

    @Test
    fun `primeiro capitulo excluido e indices marcados invalidos`() {
        val texto = livro("Um" to listOf("Fora."), "Dois" to listOf("Dentro."))

        val trecho = previa(texto, setOf(-1, 1, 9))!!

        assertEquals("Dentro.", trecho.texto)
        assertEquals(1, trecho.capitulo)
        assertFalse(trecho.avancou)
        assertNull(previa(texto, setOf(9)))
    }

    @Test
    fun `sem capitulos usa o inicio do livro`() {
        val trecho = previaDoPrimeiroCapitulo(listOf(Paragrafo(" ", 0, 0), Paragrafo("Começo.", 0, 0)), emptyList())!!

        assertEquals("Começo.", trecho.texto)
        assertNull(trecho.capitulo)
        assertEquals(1, trecho.paragrafo)
    }

    @Test
    fun `indices de capitulo invalidos nao saem da lista`() {
        val paragrafos = listOf(Paragrafo("Único.", 0, 0))
        val capitulos = listOf(Capitulo("A", 7, 9), Capitulo("B", -3, -1), Capitulo("C", -2, 50))

        val trecho = previaDoPrimeiroCapitulo(paragrafos, capitulos)!!

        assertEquals("Único.", trecho.texto)
        assertEquals(2, trecho.capitulo)
    }

    @Test
    fun `texto editado com capitulos desatualizados ou sem capitulos`() {
        val editado = listOf(Paragrafo("Texto editado.", 0, 0))
        val antigos = listOf(Capitulo("A", 0, 4), Capitulo("B", 5, 9))

        assertEquals("Texto editado.", previaDoPrimeiroCapitulo(editado, antigos)!!.texto)
        assertNull(previaDoPrimeiroCapitulo(editado, antigos, setOf(1)))
        assertEquals("Texto editado.", previaDoPrimeiroCapitulo(editado, emptyList())!!.texto)
    }

    @Test
    fun `arquivo sem texto fica indisponivel`() {
        assertNull(previaDoPrimeiroCapitulo(emptyList(), emptyList()))
        assertNull(previa(livro("Um" to listOf("", "  "), "Dois" to emptyList())))
    }

    @Test
    fun `mil paragrafos param no limite e nao mudam as listas`() {
        val texto = livro("Um" to List(1000) { "Frase número $it." }, "Dois" to listOf("SENTINELA."))
        val copia = texto.paragrafos.toList()

        val trecho = previa(texto)!!

        assertTrue(trecho.texto.startsWith("Frase número 0.\n\nFrase número 1."))
        assertTrue(trecho.texto.length <= LIMITE_DA_PREVIA)
        assertTrue(trecho.texto.endsWith("."))
        assertFalse("SENTINELA" in trecho.texto)
        assertEquals(copia, texto.paragrafos)
    }

    @Test
    fun `emoji no limite nao e partido`() {
        val inicio = "a".repeat(LIMITE_DA_PREVIA - 2)
        val trecho = previa(livro("Um" to listOf(inicio + "😀😀")))!!

        assertEquals("$inicio…", trecho.texto)
    }

    @Test
    fun `dicionario vale so no falado e respeita limite menor do motor`() {
        val texto = livro("Um" to listOf("Ana leu. Ana riu."))
        val dicionario = PronunciationDictionary(listOf(PronunciationEntry("Ana", "Anna Maria")))

        val trecho = previaDoPrimeiroCapitulo(texto.paragrafos, texto.capitulos, dicionario = dicionario, limite = 20)!!

        assertEquals("Ana leu. Ana riu.", trecho.texto)
        assertEquals("Anna Maria leu.", trecho.falado)
    }
}
