package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorteDeFraseTest {

    private val frase = "o menino correu pela estrada larga até a velha ponte de madeira"

    @Test
    fun `frase curta volta inteira`() {
        assertEquals(listOf("Olá mundo."), CorteDeFrase.partir("Olá mundo.", 80))
    }

    @Test
    fun `frase sem pontuacao final corta sem terminar parte em preposicao`() {
        // Nenhum corte chega ao mínimo da parte; no corte relaxado "estrada" e "larga" empatam perto do
        // alvo e vale o primeiro. "até" nunca fecha a 1ª parte.
        assertEquals(
            listOf("o menino correu pela estrada", "larga até a velha ponte de madeira"),
            CorteDeFrase.partir(frase, 40)
        )
    }

    @Test
    fun `travessao no fim de parte conta como pausa de corte`() {
        assertEquals(
            listOf("o menino correu pela estrada larga —", "até a velha ponte de madeira"),
            CorteDeFrase.partir("o menino correu pela estrada larga — até a velha ponte de madeira", 40)
        )
    }

    @Test
    fun `reticencias no fim da palavra contam como pausa`() {
        assertEquals(
            listOf("o menino correu pela estrada larga...", "até a velha ponte de madeira"),
            CorteDeFrase.partir("o menino correu pela estrada larga... até a velha ponte de madeira", 40)
        )
    }

    @Test
    fun `virgula antes de aspas de fecho conta como pausa`() {
        assertEquals(
            listOf("o menino correu pela estrada \"larga,\"", "até a velha ponte de madeira"),
            CorteDeFrase.partir("o menino correu pela estrada \"larga,\" até a velha ponte de madeira", 40)
        )
    }

    @Test
    fun `abreviacoes nao perdem texto nem passam do limite`() {
        val texto = "o Dr. Silva e a Sra. Lima foram ao mercado comprar pão etc. e voltaram cedo"
        val partes = CorteDeFrase.partir(texto, 40)
        assertEquals(texto, partes.joinToString(" "))
        assertTrue(partes.all { it.length <= 40 })
    }

    @Test
    fun `abreviacao de tratamento nunca fecha parte`() {
        // Sem a regra, a 2ª parte terminava em "Sra." e "Cardoso" ia para a seguinte.
        assertEquals(
            listOf("ontem à tarde", "encontramos a Sra. Cardoso", "na feira da cidade"),
            CorteDeFrase.partir("ontem à tarde encontramos a Sra. Cardoso na feira da cidade", 28)
        )
    }

    @Test
    fun `abreviacao depois de parentese ou aspas tambem nao fecha parte`() {
        // Sem aparar o "(" do início, a 1ª parte terminava em "(Sr.".
        assertEquals(
            listOf("ontem à noite vimos", "o (Sr. Almeida) perto", "da praça central"),
            CorteDeFrase.partir("ontem à noite vimos o (Sr. Almeida) perto da praça central", 30)
        )
    }

    @Test
    fun `inicial do nome nunca fecha parte`() {
        // Sem a regra, a 1ª parte era "o livro de J. R.".
        assertEquals(
            listOf("o livro de J. R. Tolkien", "ficou na estante", "da sala principal"),
            CorteDeFrase.partir("o livro de J. R. Tolkien ficou na estante da sala principal", 25)
        )
    }

    @Test
    fun `virgula dentro das aspas ganha do corte neutro`() {
        val texto = "naquela tarde cinzenta ele parou na porta e gritou \"corre,\" " +
            "depois ficou muito tempo olhando a rua vazia lá fora"
        assertEquals(
            listOf(
                "naquela tarde cinzenta ele parou na porta e gritou \"corre,\"",
                "depois ficou muito tempo olhando a rua vazia lá fora"
            ),
            CorteDeFrase.partir(texto, 60)
        )
    }

    @Test
    fun `reticencias ganham do corte neutro`() {
        val texto = "naquela tarde cinzenta ele parou na porta e pensou talvez... " +
            "depois ficou muito tempo olhando a rua vazia lá fora"
        assertEquals(
            listOf(
                "naquela tarde cinzenta ele parou na porta e pensou talvez...",
                "depois ficou muito tempo olhando a rua vazia lá fora"
            ),
            CorteDeFrase.partir(texto, 60)
        )
    }

    @Test
    fun `texto vazio devolve uma parte vazia`() {
        assertEquals(listOf(""), CorteDeFrase.partir("", 40))
    }

    @Test
    fun `so espacos dentro do limite voltam sem mudar`() {
        assertEquals(listOf("   "), CorteDeFrase.partir("   ", 40))
    }

    @Test
    fun `so espacos acima do limite nao geram parte nenhuma`() {
        // Comportamento atual: sem palavras, a lista sai vazia (quem chama precisa tratar).
        assertEquals(emptyList<String>(), CorteDeFrase.partir("   ", 2))
    }

    @Test
    fun `limite menor que a parte minima usa o corte neutro relaxado`() {
        assertEquals(
            listOf("aaaa bbbb", "cccc dddd eeee ffff"),
            CorteDeFrase.partir("aaaa bbbb cccc dddd eeee ffff", 20)
        )
    }

    @Test
    fun `palavra maior que o limite fica inteira`() {
        assertEquals(
            listOf("abcdefghijklmnop", "qr"),
            CorteDeFrase.partir("abcdefghijklmnop qr", 5)
        )
    }
}
