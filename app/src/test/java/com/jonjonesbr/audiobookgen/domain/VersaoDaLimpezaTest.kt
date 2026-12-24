package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class VersaoDaLimpezaTest {

    @Test
    fun constanteIgualNoKotlinENoPython() {
        // Gradle roda os testes com o diretório do módulo (app/) como atual.
        val fonte = File("src/main/python/smart_cleaner.py").readText(Charsets.UTF_8)
        val regex = Regex("""(?m)^VERSAO_LIMPEZA\s*=\s*(\d+)""")
        val versaoPython = regex.find(fonte)?.groupValues?.get(1)?.toInt()
        assertEquals(VERSAO_DA_LIMPEZA, versaoPython)
    }

    @Test
    fun backupSemVersaoVale1() {
        assertEquals(1, versaoDoJson(JSONObject("{}")))
        assertEquals(1, versaoDoJson(JSONObject("{\"limpeza\":0}")))
        assertEquals(2, versaoDoJson(JSONObject("{\"limpeza\":2}")))
    }

    @Test
    fun versoesAMigrarIgnoraAVersaoAtual() {
        assertEquals(emptyList<Int>(), versoesAMigrar(2, null, listOf(2, 2), atual = 2))
        assertEquals(listOf(1), versoesAMigrar(1, null, listOf(2, 2), atual = 2))
        assertEquals(listOf(1, 2), versoesAMigrar(2, null, listOf(1, 2, 1), atual = 3))
    }

    @Test
    fun personagensTemVersaoPropria() {
        // Posição já na atual, personagens ainda na antiga: só os personagens entram na migração.
        assertEquals(listOf(1), versoesAMigrar(2, 1, emptyList(), atual = 2))
        assertEquals(emptyList<Int>(), versoesAMigrar(null, null, emptyList(), atual = 2))
    }
}
