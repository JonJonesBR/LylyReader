package com.jonjonesbr.audiobookgen.domain

import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TextoExtraidoJsonTest {

    private val texto = TextoExtraido(
        capitulos = listOf(Capitulo("Um \"começo\"", 0, 1), Capitulo("Dois", 2, 2)),
        paragrafos = listOf(Paragrafo("Olá,\nmundo", 0, 0), Paragrafo("— Fala", 12, 0), Paragrafo("Fim", 20, 1)),
        totalChars = 23
    )

    @Test
    fun `ida e volta com removidas preserva tudo`() {
        val saida = StringWriter()
        TextoExtraidoJson.paraCache(saida, texto, removidas = 7)
        assertEquals(texto to 7, TextoExtraidoJson.doCacheComRemovidas(saida.toString().reader()))
    }

    @Test
    fun `cache antigo sem o campo de removidas conta zero`() {
        val json = """{"c": [["Um", 0, 1]], "p": [["Oi", 0, 0]], "t": 2}"""
        assertEquals(TextoExtraido(listOf(Capitulo("Um", 0, 1)), listOf(Paragrafo("Oi", 0, 0)), 2) to 0,
            TextoExtraidoJson.doCacheComRemovidas(json.reader()))
    }

    @Test
    fun cacheAceitaCamposExtrasEParagrafoMaiorQueOBuffer() {
        val longo = "Água e sol. ".repeat(2000)
        val json = """{"t":3,"extra":[1,2],"p":[["$longo",1,2]],"c":[],"r":4}"""
        val (lido, removidas) = TextoExtraidoJson.doCacheComRemovidas(json.reader())
        assertEquals(Paragrafo(longo, 1, 2), lido.paragrafos.single())
        assertEquals(4, removidas)
    }

    @Test(expected = java.io.IOException::class)
    fun `cache estragado lanca excecao para ser descartado`() {
        TextoExtraidoJson.doCacheComRemovidas("{\"c\": [".reader())
    }

    @Test
    fun `le o formato da extracao do python`() {
        val json = """
            {"t":9,"c":[["",0,0]],"p":[["Oi",0,0]]}
        """.trimIndent()
        val lido = TextoExtraidoJson.daExtracao(json, "Sem título").getOrThrow()
        assertEquals("Sem título", lido.capitulos.single().titulo)
        assertEquals(Paragrafo("Oi", 0, 0), lido.paragrafos.single())
        assertEquals(9, lido.totalChars)
    }

    @Test
    fun limpezaReaproveitaOriginalERemoveLinhasSemMisturarCapitulos() {
        val json = """{"d":[null,"","Fim!"],"r":1}"""
        val (limpo, n) = TextoExtraidoJson.doCacheComRemovidas(json.reader(), texto)
        assertEquals(1, n)
        assertTrue(limpo.paragrafos.first() === texto.paragrafos.first())
        val inicio = texto.paragrafos.first().texto.length + 2
        assertEquals(Paragrafo("Fim!", inicio, 1), limpo.paragrafos.last())
        assertEquals(inicio + 6, limpo.totalChars)
        assertEquals(1, limpo.capitulos.last().indiceParagrafoInicio)
        val curto = """{"d":[null,""],"r":1}"""
        assertTrue(runCatching { TextoExtraidoJson.doCacheComRemovidas(curto.reader(), texto) }.isFailure)
    }

    @Test
    fun `erro da extracao vira falha com a mensagem`() {
        val resultado = TextoExtraidoJson.daExtracao("""{"ok": false, "erro": "PDF escaneado"}""", "x")
        assertTrue(resultado.isFailure)
        assertEquals("PDF escaneado", resultado.exceptionOrNull()?.message)
    }

    @Test
    fun `preserva tipo estrutural e estilos inline mantendo formato compacto de 3 campos para corpo simples`() {
        val rico = TextoExtraido(
            capitulos = listOf(Capitulo("Cap 1", 0, 2)),
            paragrafos = listOf(
                Paragrafo("Capítulo 1", 0, 0, TipoParagrafo.TITULO),
                Paragrafo(
                    "Ele pensou em voltar.",
                    10,
                    0,
                    TipoParagrafo.CORPO,
                    listOf(EstiloInline(4, 10, TipoEstiloInline.ITALICO))
                ),
                Paragrafo("Texto simples.", 32, 0)
            ),
            totalChars = 46
        )
        val saida = StringWriter()
        TextoExtraidoJson.paraCache(saida, rico, removidas = 2)
        val json = saida.toString()
        assertTrue(json.contains("""["Texto simples.",32,0]"""))

        val (lido, removidas) = TextoExtraidoJson.doCacheComRemovidas(json.reader())
        assertEquals(2, removidas)
        assertEquals(rico, lido)
    }
}
