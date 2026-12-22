package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.tts.TrechosSupertonic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenciaNarracaoTest {
    @Test fun `intervalos da guiada preservam os casos compartilhados`() {
        val recurso = checkNotNull(javaClass.getResourceAsStream("/narracao/casos.tsv"))
        val linhas = recurso.bufferedReader(Charsets.UTF_8).use { it.readLines() }.drop(1)
        assertTrue(linhas.size >= 21)
        for (linha in linhas) {
            val campos = linha.split('\t')
            assertEquals(6, campos.size)
            val (id, _, texto) = campos
            val (limites, normalizacao) = campos.drop(3)
            assertEquals("espacos_entre_blocos", normalizacao)
            val esperados = limites.split(',').map { intervalo ->
                val partes = intervalo.split('-')
                partes[0].toInt() to partes[1].toInt()
            }
            val unidades = oracoesDoParagrafo(texto, "supertonic-v3-pt")
            val obtidos = unidades.map { it.charsAcumulados to it.charsAcumulados + it.texto.length }
            assertEquals(id, esperados, obtidos)
            var cursor = 0
            for ((indice, unidade) in unidades.withIndex()) {
                val (inicio, fim) = obtidos[indice]
                assertTrue(id, inicio >= cursor && fim <= texto.length)
                assertTrue(id, texto.substring(cursor, inicio).all { it == ' ' })
                assertEquals(id, texto.substring(inicio, fim), unidade.texto)
                cursor = fim
            }
            assertTrue(id, texto.substring(cursor).all { it == ' ' })
            if (id == "F5") {
                assertEquals(2, unidades.size)
                assertEquals(unidades.first().texto + ",", unidades.first().textoParaSintese)
                assertEquals(unidades.last().texto, unidades.last().textoParaSintese)
            }
            if (id == "F3") {
                assertTrue(texto.length > TrechosSupertonic.MAX_CHARS)
                assertTrue(unidades.size > 1)
                assertTrue(unidades.first().texto.startsWith("INICIO"))
                assertTrue(unidades.any { "SENTINELA" in it.texto })
                assertTrue(unidades.last().texto.endsWith("FIM"))
            }
        }
    }
}
