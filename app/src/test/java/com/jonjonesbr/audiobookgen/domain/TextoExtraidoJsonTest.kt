package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextoExtraidoJsonTest {

    private val texto = TextoExtraido(
        capitulos = listOf(Capitulo("Um \"começo\"", 0, 1), Capitulo("Dois", 2, 2)),
        paragrafos = listOf(Paragrafo("Olá,\nmundo", 0, 0), Paragrafo("— Fala", 12, 0), Paragrafo("Fim", 20, 1)),
        totalChars = 23
    )

    @Test
    fun `ida e volta com removidas preserva tudo`() {
        val json = TextoExtraidoJson.paraCache(texto, removidas = 7)
        assertEquals(texto to 7, TextoExtraidoJson.doCacheComRemovidas(json))
    }

    @Test
    fun `cache antigo sem o campo de removidas conta zero`() {
        val json = """{"c": [["Um", 0, 1]], "p": [["Oi", 0, 0]], "t": 2}"""
        assertEquals(TextoExtraido(listOf(Capitulo("Um", 0, 1)), listOf(Paragrafo("Oi", 0, 0)), 2) to 0,
            TextoExtraidoJson.doCacheComRemovidas(json))
    }

    @Test(expected = org.json.JSONException::class)
    fun `cache estragado lanca excecao para ser descartado`() {
        TextoExtraidoJson.doCacheComRemovidas("{\"c\": [")
    }

    @Test
    fun `le o formato da extracao do python`() {
        val json = """
            {"ok": true, "total_chars": 9,
             "capitulos": [{"titulo": "", "inicio": 0, "fim": 0}],
             "paragrafos": [{"texto": "Oi", "char_offset": 0, "capitulo_idx": 0}]}
        """.trimIndent()
        val lido = TextoExtraidoJson.daExtracao(json, "Sem título").getOrThrow()
        assertEquals("Sem título", lido.capitulos.single().titulo)
        assertEquals(Paragrafo("Oi", 0, 0), lido.paragrafos.single())
        assertEquals(9, lido.totalChars)
    }

    @Test
    fun `erro da extracao vira falha com a mensagem`() {
        val resultado = TextoExtraidoJson.daExtracao("""{"ok": false, "erro": "PDF escaneado"}""", "x")
        assertTrue(resultado.isFailure)
        assertEquals("PDF escaneado", resultado.exceptionOrNull()?.message)
    }
}
