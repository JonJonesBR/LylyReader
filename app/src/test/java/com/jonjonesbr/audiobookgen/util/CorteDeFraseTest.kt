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
    fun `reticencias no fim da palavra nao contam como pausa e o corte segue`() {
        // Comportamento atual: "..." não é pontuação de corte; o corte acontece na mesma posição neutra.
        assertEquals(
            listOf("o menino correu pela estrada larga...", "até a velha ponte de madeira"),
            CorteDeFrase.partir("o menino correu pela estrada larga... até a velha ponte de madeira", 40)
        )
    }

    @Test
    fun `aspas no fim da palavra nao impedem o corte`() {
        assertEquals(
            listOf("o menino correu pela estrada \"larga,\"", "até a velha ponte de madeira"),
            CorteDeFrase.partir("o menino correu pela estrada \"larga,\" até a velha ponte de madeira", 40)
        )
    }

    @Test
    fun `abreviacoes sao palavras comuns e o texto volta inteiro`() {
        // Sr., Dr., Sra. e etc. não têm tratamento próprio: o teste só garante que nada se perde nem passa do limite.
        val texto = "o Dr. Silva e a Sra. Lima foram ao mercado comprar pão etc. e voltaram cedo"
        val partes = CorteDeFrase.partir(texto, 40)
        assertEquals(texto, partes.joinToString(" "))
        assertTrue(partes.all { it.length <= 40 })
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
