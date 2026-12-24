package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DivisorDeOracoesTest {

    @Test
    fun `divide frases simples terminadas em ponto`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "Primeira oração. Segunda oração! Terceira?"
        )
        assertEquals(3, oracoes.size)
        assertEquals("Primeira oração.", oracoes[0].texto)
        assertEquals("Segunda oração!", oracoes[1].texto)
        assertEquals("Terceira?", oracoes[2].texto)
    }

    @Test
    fun `posicao de cada oracao e a real no paragrafo, com os espacos`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "Aaa. Bbbb! Cccccc."
        )
        assertEquals(0, oracoes[0].charsAcumulados)
        assertEquals("Aaa. ".length, oracoes[1].charsAcumulados)
        assertEquals("Aaa. Bbbb! ".length, oracoes[2].charsAcumulados)
    }

    @Test
    fun `posicao bate com o texto mesmo com espacos repetidos e quebras de linha`() {
        // Antes a posição somava só os tamanhos: o destaque ficava atrás da voz a cada frase.
        val texto = "  Primeira frase.  Segunda frase!\nTerceira?   Quarta."
        val oracoes = DivisorDeOracoes.dividirEmOracoes(texto)
        assertEquals(4, oracoes.size)
        for (o in oracoes) assertTrue(o.texto, texto.startsWith(o.texto, o.charsAcumulados))
    }

    @Test
    fun `aspas angulares fecham a frase`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes("Ele disse: «Vamos já.» Y se fue.")
        assertEquals(2, oracoes.size)
        assertEquals("Ele disse: «Vamos já.»", oracoes[0].texto)
        assertEquals("Y se fue.", oracoes[1].texto)
    }

    @Test
    fun `mantem pontuacao no texto e remove espacos das bordas`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes("  Olá mundo.  Tudo bem?  ")
        assertEquals(2, oracoes.size)
        assertEquals("Olá mundo.", oracoes[0].texto)
        assertEquals("Tudo bem?", oracoes[1].texto)
    }

    @Test
    fun `abreviatura de tratamento nao quebra a frase`() {
        // Antes "Sr." virava unidade própria e o motor (Pocket/Supertonic) lia ruído ou pulava a palavra.
        val oracoes = DivisorDeOracoes.dividirEmOracoes("O Sr. Silva foi. Ele voltou.")
        assertEquals(2, oracoes.size)
        assertEquals("O Sr. Silva foi.", oracoes[0].texto)
        assertEquals("Ele voltou.", oracoes[1].texto)
    }

    @Test
    fun `nao corta ponto decimal`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes("O valor é 1.234,56 reais. Certo?")
        assertEquals(2, oracoes.size)
        assertEquals("O valor é 1.234,56 reais.", oracoes[0].texto)
        assertEquals("Certo?", oracoes[1].texto)
    }

    @Test
    fun `engloba aspas e parenteses de fechamento na oracao`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "Ele disse: \"Vamos já!\" E saiu."
        )
        assertEquals(2, oracoes.size)
        assertEquals("Ele disse: \"Vamos já!\"", oracoes[0].texto)
        assertEquals("E saiu.", oracoes[1].texto)
    }

    @Test
    fun `sem pontuacao vira uma oracao unica`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes("texto sem pontuação nenhuma aqui")
        assertEquals(1, oracoes.size)
        assertEquals("texto sem pontuação nenhuma aqui", oracoes[0].texto)
    }

    @Test
    fun `reticencias formam uma oracao`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes("Ele hesitou… e então falou. Fim.")
        assertEquals(3, oracoes.size)
        assertEquals("Ele hesitou…", oracoes[0].texto)
        assertEquals("e então falou.", oracoes[1].texto)
        assertEquals("Fim.", oracoes[2].texto)
    }

    @Test
    fun `texto vazio ou branco retorna lista vazia`() {
        assertTrue(DivisorDeOracoes.dividirEmOracoes("").isEmpty())
        assertTrue(DivisorDeOracoes.dividirEmOracoes("   \n  ").isEmpty())
    }

    @Test
    fun `paragrafo longo real de livro divide em varias oracoes contínuas`() {
        val texto = "NOITE OUTRA VEZ. A Pousada Marco do Percurso estava em silêncio, " +
            "e era um silêncio de três partes. A parte mais óbvia era uma quietude oca " +
            "e repleta de ecos. Dentro da pousada, uma dupla de homens se encolhia num " +
            "canto do bar. Os dois bebiam sem pressa."
        val oracoes = DivisorDeOracoes.dividirEmOracoes(texto)
        assertEquals(5, oracoes.size)
        assertEquals("NOITE OUTRA VEZ.", oracoes[0].texto)
        assertEquals("Os dois bebiam sem pressa.", oracoes.last().texto)
        // A última oração termina no fim do parágrafo.
        assertEquals(texto.length, oracoes.last().charsAcumulados + oracoes.last().texto.length)
    }

    @Test
    fun `agrupa oracoes curtas na seguinte`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "Oi. Como vai? Tudo bem com você e sua família hoje?"
        )
        // Todas as orações são curtas: agrupa numa unidade única.
        val agrupadas = DivisorDeOracoes.agruparOracoesCurta(oracoes)
        assertEquals(1, agrupadas.size)
        assertEquals("Oi. Como vai? Tudo bem com você e sua família hoje?", agrupadas[0].texto)
    }

    @Test
    fun `agrupa apenas ate o teto e preserva oracoes longas`() {
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "Curta um. Curta dois. " +
                "Esta é uma oração longa com conteúdo suficiente para passar do mínimo " +
                "de caracteres e ficar sozinha na unidade. Curta três."
        )
        val agrupadas = DivisorDeOracoes.agruparOracoesCurta(oracoes)
        // As duas curtas iniciais fundem com a longa? Não — a longa não cabe no teto junto
        // com as curtas, então elas fundem entre si até o teto e a longa segue sozinha.
        assertTrue(agrupadas.size <= oracoes.size)
        assertTrue(agrupadas.first().texto.length >= 2)
        assertTrue(agrupadas.any { it.texto.length >= 60 })
    }

    @Test
    fun `agrupamento mantem charsAcumulados coerentes`() {
        val texto = "Primeira frase com tamanho suficiente. Segunda. Terceira também longa o bastante aqui."
        val agrupadas = DivisorDeOracoes.agruparOracoesCurta(DivisorDeOracoes.dividirEmOracoes(texto))
        // Cada grupo começa onde começa a sua primeira oração.
        for (o in agrupadas) assertTrue(o.texto, texto.startsWith(o.texto, o.charsAcumulados))
    }

    @Test
    fun `nao corta depois de abreviacao de tratamento`() {
        val o = DivisorDeOracoes.dividirEmOracoes("O Dr. Silva chegou cedo. A Sra. Lopes saiu.")
        assertEquals(listOf("O Dr. Silva chegou cedo.", "A Sra. Lopes saiu."), o.map { it.texto })
    }

    @Test
    fun `nao corta depois de inicial solta mas corta fim de frase comum`() {
        val o = DivisorDeOracoes.dividirEmOracoes("Leu J. K. Rowling. Depois dormiu.")
        assertEquals(listOf("Leu J. K. Rowling.", "Depois dormiu."), o.map { it.texto })
    }

    @Test
    fun `abreviacao seguida de maiuscula nao divide a frase`() {
        val o = DivisorDeOracoes.dividirEmOracoes("Ele chamou o Sr. Depois saiu.")
        assertEquals(1, o.size)
    }

    private val fraseLonga = "Ela atravessou a praça devagar, olhando as vitrines apagadas, as portas fechadas, " +
        "os bancos vazios e a fonte que já não jorrava água havia anos, e lembrou-se então do pai, " +
        "que a levava ali todos os domingos sem falta."

    private val fraseComVirgula = "Esta frase começa com um trecho bem comprido antes da vírgula, " +
        "e depois continua por muitas outras palavras até ficar longa demais para caber no limite de caracteres " +
        "definido."

    @Test
    fun `oracao curta fica intacta ao partir longas`() {
        val oracoes = listOf(OracaoGuia("Frase curta.", 4))
        assertEquals(oracoes, DivisorDeOracoes.partirLongas(oracoes, 120))
    }

    @Test
    fun `frase longa vira partes ate o limite sem perder texto e com posicao real`() {
        val paragrafo = "Frase curta. $fraseLonga"
        val oracoes = DivisorDeOracoes.partirLongas(DivisorDeOracoes.dividirEmOracoes(paragrafo), 120)
        val partes = oracoes.drop(1)
        assertTrue(partes.size > 1)
        assertTrue(oracoes.all { it.texto.length <= 120 })
        assertEquals(
            fraseLonga.split(Regex("\\s+")),
            partes.joinToString(" ") { it.texto }.split(Regex("\\s+"))
        )
        for (o in oracoes) {
            assertEquals(o.texto, paragrafo.substring(o.charsAcumulados, o.charsAcumulados + o.texto.length))
        }
        assertFalse(oracoes[0].continuacao)
        assertFalse(partes.first().continuacao)
        assertTrue(partes.drop(1).all { it.continuacao })
    }

    @Test
    fun `corte da frase longa prefere a virgula depois da metade do limite`() {
        val partes = DivisorDeOracoes.partirFrase(fraseComVirgula, 120)
        assertTrue(partes.size > 1)
        assertTrue(partes[0].endsWith(","))
        assertTrue(partes.all { it.length <= 120 })
    }

    @Test
    fun `frase longa sem pontuacao corta entre palavras`() {
        val semPontuacao = "sem pontuação nenhuma nesta frase longa ".repeat(6).trim()
        val partes = DivisorDeOracoes.partirFrase(semPontuacao, 120)
        assertTrue(partes.size > 1)
        assertTrue(partes.all { it.length <= 120 })
        assertEquals(
            semPontuacao.split(Regex("\\s+")),
            partes.joinToString(" ").split(Regex("\\s+"))
        )
    }

    @Test
    fun `espaco duplo e quebra de linha dentro da frase longa mantem o inicio exato`() {
        val longa = fraseLonga.replace(", ", ",  ").replace(" e ", "\n e ")
        val paragrafo = "Início curto. $longa"
        val oracoes = DivisorDeOracoes.partirLongas(DivisorDeOracoes.dividirEmOracoes(paragrafo), 120)
        val partes = oracoes.drop(1)
        assertTrue(partes.size > 1)
        for (o in partes) {
            assertTrue(paragrafo.startsWith(o.texto.substringBefore(' '), o.charsAcumulados))
        }
        assertEquals(
            fraseLonga.split(Regex("\\s+")),
            partes.joinToString(" ") { it.texto }.split(Regex("\\s+"))
        )
    }

    @Test
    fun `palavra maior que o limite fica inteira, sem laco infinito`() {
        val url = "https://exemplo.org/" + "a".repeat(130)
        assertEquals(listOf(OracaoGuia(url, 0)), DivisorDeOracoes.partirLongas(listOf(OracaoGuia(url, 0)), 120))
    }

    private val fraseDeDuasPartes = "Tinha pedaços de capim no cabelo e seu blusão da Academia do FBI estava " +
        "manchado porque tivera que se atirar ao chão sob o fogo num exercício de aprisionamento " +
        "em condições especiais durante toda a madrugada chuvosa"

    private val palavrasDeLigacao = setOf(
        "o", "a", "os", "as", "um", "uma", "de", "do", "da", "dos", "das", "em", "no", "na", "ao", "à",
        "por", "para", "com", "sem", "sob", "sobre", "até", "entre", "contra", "desde", "e", "ou", "mas",
        "que", "se", "como", "quando", "porque", "pois", "onde", "meu", "seu", "não", "já", "mais", "me", "te"
    )

    /** Última palavra da parte, sem pontuação final, em minúsculas: é ela que não pode fechar uma parte. */
    private fun terminaEmPalavraDeLigacao(parte: String): Boolean =
        parte.substringAfterLast(' ').trimEnd { !it.isLetterOrDigit() }.lowercase() in palavrasDeLigacao

    @Test
    fun `frase longa sem virgula vira duas partes balanceadas sem termino de ligacao`() {
        val partes = DivisorDeOracoes.partirFrase(fraseDeDuasPartes, 120)
        assertEquals(2, partes.size)
        assertTrue(partes.all { it.length in 35..120 })
        assertTrue(partes.none { terminaEmPalavraDeLigacao(it) })
        assertEquals(
            fraseDeDuasPartes.split(Regex("\\s+")),
            partes.joinToString(" ").split(Regex("\\s+"))
        )
    }

    @Test
    fun `corte da frase com virgulas cai na virgula mais perto do alvo`() {
        val partes = DivisorDeOracoes.partirFrase(fraseLonga, 120)
        assertEquals("Ela atravessou a praça devagar, olhando as vitrines apagadas, as portas fechadas,", partes[0])
        assertTrue(partes.all { it.length <= 120 })
    }

    @Test
    fun `sem ponto de corte permitido cai no corte guloso sem passar do limite nem perder texto`() {
        val sobreTudo = "sobre entre contra desde ".repeat(12).trim()
        val partes = DivisorDeOracoes.partirFrase(sobreTudo, 120)
        assertTrue(partes.size > 1)
        assertTrue(partes.all { it.length <= 120 })
        assertEquals(
            sobreTudo.split(Regex("\\s+")),
            partes.joinToString(" ").split(Regex("\\s+"))
        )
    }

    @Test
    fun `frase curta ou no limite fica intacta ao partir`() {
        assertEquals(listOf("Frase curta."), DivisorDeOracoes.partirFrase("Frase curta.", 120))
        val noLimite = "a".repeat(120)
        assertEquals(listOf(noLimite), DivisorDeOracoes.partirFrase(noLimite, 120))
    }

    @Test
    fun `palavra unica maior que o limite fica inteira numa parte so`() {
        assertEquals(listOf("a".repeat(130)), DivisorDeOracoes.partirFrase("a".repeat(130), 120))
    }

    @Test
    fun `nao corta em Dr, decimal nem URL, mas corta no fim de frase`() {
        // O texto da tela traz "Dr.", "2.5" e a URL com pontos; só o ponto final de frase separa orações.
        val oracoes = DivisorDeOracoes.dividirEmOracoes(
            "O Dr. Watson pagou R\$ 2.5 milhões às 7:45. Veja https://exemplo.org/a. Fim."
        )
        assertEquals(
            listOf(
                "O Dr. Watson pagou R\$ 2.5 milhões às 7:45.",
                "Veja https://exemplo.org/a.",
                "Fim."
            ),
            oracoes.map { it.texto }
        )
    }
}
