@file:Suppress("MaxLineLength")

package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger

/**
 * Compara o porte Kotlin com as saídas gravadas pelo Python do dizione-ptbr (`golden.sample.json`).
 * O léxico e a tabela são lidos de `app/src/main/assets/dizione-ptbr/`; o cwd dos testes do Gradle é `app/`.
 */
@Suppress("UNCHECKED_CAST")
class DizionePtbrTest {

    @Test
    fun golden_tem_as_chaves_esperadas() {
        assertEquals(
            setOf("sentences", "edge", "words_rules", "words_lex", "numbers", "normalize"),
            golden.keys,
        )
    }

    @Test
    fun frasesDoGoldenTemFonemasIguaisAoPython() {
        comparar("fonemas das frases", pares("sentences", 1)) { renderizarFones(dizione.phonemes(it)) }
    }

    @Test
    fun frasesDoGoldenTemPedacosIguaisAoPython() {
        comparar("pedaços das frases", paresJson("sentences", 2)) { canonico(pedacosParaLista(dizione.pieces(it))) }
    }

    @Test
    fun casosDeBordaTemFonemasIguaisAoPython() {
        comparar("fonemas (borda)", pares("edge", 1)) { renderizarFones(dizione.phonemes(it)) }
    }

    @Test
    fun casosDeBordaTemPedacosIguaisAoPython() {
        comparar("pedaços (borda)", paresJson("edge", 2)) { canonico(pedacosParaLista(dizione.pieces(it))) }
    }

    @Test
    fun casosDeBordaTemNormalizacaoIgualAoPython() {
        comparar("normalize (borda)", pares("edge", 3)) { dizione.normalize(it) }
    }

    @Test
    fun chaveNormalizeDoGoldenBateSeHouverLinhas() {
        // O golden de amostra traz essa lista vazia; o formato esperado é [entrada, saída]. Sem linhas, nada a comparar.
        for (linha in linhas("normalize")) {
            assertEquals(linha[1] as String, dizione.normalize(linha[0] as String))
        }
    }

    @Test
    fun palavrasSemLexicoBatemComAsRegrasDoPython() {
        comparar("regras sem léxico", pares("words_rules", 1)) { renderizarFones(dizione.pronounce(it, false)) }
    }

    @Test
    fun palavrasDoLexicoBatemComOPython() {
        comparar("léxico", pares("words_lex", 1)) { renderizarFones(dizione.pronounce(it)) }
    }

    @Test
    fun numerosMasculinosBatemComOPython() {
        comparar("números", paresNumeros(1)) { dizione.numberToWords(BigInteger(it)) }
    }

    @Test
    fun numerosFemininosBatemComOPython() {
        comparar("números femininos", paresNumeros(2)) { dizione.numberToWords(BigInteger(it), true) }
    }

    @Test
    fun tabelaDeSimbolosTemOs55DaOrdemDoPython() {
        assertEquals(55, DizioneSimbolos.SIMBOLOS.size)
        assertEquals(0, DizioneSimbolos.ID.getValue("<pad>"))
        assertEquals(16, DizioneSimbolos.ID.getValue("…"))
        assertEquals(17, DizioneSimbolos.ID.getValue("p"))
        assertEquals(42, DizioneSimbolos.ID.getValue("a"))
        assertEquals(54, DizioneSimbolos.ID.getValue("ũ"))
    }

    @Test
    fun modeloMarcaSpSoEntrePalavrasEBordas() {
        val f = dizione.phonemize("Oi, tudo bem?")
        assertEquals("<bos>", f.simbolos.first())
        assertEquals("<eos>", f.simbolos.last())
        assertEquals(1, f.simbolos.count { it == "<sp>" })
        assertTrue(f.ids.all { it in 0L until 55L })
        assertEquals(f.ids.size, f.tonica.size)
    }

    @Test(expected = NadaParaPronunciar::class)
    fun soPontuacaoNaoTemOQuePronunciar() {
        dizione.phonemize("...")
    }

    @Test(expected = IllegalArgumentException::class)
    fun textoVazioEhRecusado() {
        dizione.phonemize("   ")
    }

    // ───────────────────────────── apoio ─────────────────────────────

    private val dizione: DizionePtbr get() = DIZIONE

    private val golden: Map<String, Any?> = lerGolden()

    private fun lerGolden(): Map<String, Any?> {
        val fluxo = javaClass.classLoader!!.getResourceAsStream("dizione/golden.sample.json")!!
        val texto = fluxo.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return JsonMinimo.ler(texto) as Map<String, Any?>
    }

    private fun linhas(chave: String): List<List<Any?>> = golden.getValue(chave) as List<List<Any?>>

    /** Pares [entrada, saída] tirados da coluna [coluna] de cada linha do golden. */
    private fun pares(chave: String, coluna: Int): List<Pair<String, String>> =
        linhas(chave).map { Pair(it[0] as String, it[coluna] as String) }

    /** Como [pares], mas a saída gravada é JSON (pedaços) e vira a forma canônica para comparar. */
    private fun paresJson(chave: String, coluna: Int): List<Pair<String, String>> =
        linhas(chave).map { Pair(it[0] as String, canonico(JsonMinimo.ler(it[coluna] as String))) }

    private fun paresNumeros(coluna: Int): List<Pair<String, String>> =
        linhas("numbers").map { Pair(it[0] as String, it[coluna] as String) }

    private fun comparar(nome: String, casos: List<Pair<String, String>>, f: (String) -> String) {
        assertTrue("$nome: o golden não traz casos", casos.isNotEmpty())
        val diferencas = ArrayList<String>()
        for ((entrada, esperado) in casos) {
            val obtido = f(entrada)
            if (obtido != esperado) diferencas.add("$entrada\n  py: $esperado\n  kt: $obtido")
        }
        assertTrue(
            "$nome: ${diferencas.size}/${casos.size} diferem:\n${diferencas.take(8).joinToString("\n")}",
            diferencas.isEmpty(),
        )
    }

    /** Mesma forma do `str(Phonemes)` do Python: fones separados por espaço, tônica com ˈ. */
    private fun renderizarFones(lista: List<Fone>): String =
        lista.joinToString(" ") { (if (it.tonica != 0) "ˈ" else "") + it.simbolo }

    /** Pedaços no formato JSON do golden: [false, [[["o", 0], ...]]] para palavras, [true, ","] para pontuação. */
    private fun pedacosParaLista(pedacos: List<Pedaco>): List<Any> = pedacos.map { p ->
        when (p) {
            is Pedaco.Pontuacao -> listOf(true, p.sinal)
            is Pedaco.Palavras -> listOf(false, p.palavras.map { palavra -> palavra.map { listOf(it.simbolo, it.tonica) } })
        }
    }

    private fun canonico(v: Any?): String = when (v) {
        null -> "null"
        is String -> "\"$v\""
        is List<*> -> v.joinToString(",", "[", "]") { canonico(it) }
        else -> v.toString()
    }

    private companion object {
        val DIZIONE: DizionePtbr by lazy {
            DizionePtbr(
                abrirLexico = { File("src/main/assets/dizione-ptbr/lexicon.tsv").inputStream() },
                abrirTabelaAbertura = { File("src/main/assets/dizione-ptbr/open_table.json").inputStream() },
            )
        }
    }
}
