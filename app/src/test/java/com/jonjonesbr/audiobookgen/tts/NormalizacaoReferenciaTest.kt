package com.jonjonesbr.audiobookgen.tts

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Confere o caminho rápido em Kotlin ([NormalizacaoRapida]) com as saídas que o Python gravou
 * em `normalizacao_referencia.json`. O mesmo arquivo é lido por `test_normalizacao_referencia.py`.
 */
class NormalizacaoReferenciaTest {

    private fun carregarCasos(): JSONArray {
        val fluxo = javaClass.classLoader!!.getResourceAsStream("normalizacao_referencia.json")
            ?: error("normalizacao_referencia.json não está nos recursos de teste")
        return JSONArray(fluxo.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    @Test
    fun todosOsCasosDoJsonDevolvemASaidaDoPython() {
        val casos = carregarCasos()
        for (i in 0 until casos.length()) {
            val caso = casos.getJSONObject(i)
            val entrada = caso.getString("entrada")
            val idioma = caso.getString("idioma")
            val semTravessoes = caso.getJSONObject("opcoes").getBoolean("semTravessoes")
            val obtido = NormalizacaoRapida.tentarNormalizar(entrada, semTravessoes, idioma)
            assertEquals(
                "Caso $i ($idioma, semTravessoes=$semTravessoes): $entrada",
                caso.getString("saida"),
                obtido
            )
        }
    }

    @Test
    fun jsonTemCasosEmPortuguesEIngles() {
        val casos = carregarCasos()
        val idiomas = (0 until casos.length()).map { casos.getJSONObject(it).getString("idioma") }
        assertTrue(idiomas.contains("pt"))
        assertTrue(idiomas.any { it.startsWith("en") })
    }
}
