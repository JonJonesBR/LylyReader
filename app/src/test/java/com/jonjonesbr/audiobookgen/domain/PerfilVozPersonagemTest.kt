package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PerfilVozPersonagemTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun perfilNormalizaLimitesEGeraResumo() {
        val extremo = PerfilVozPersonagem(tomMeiosTons = 99, agudosDb = -5, velocidadePct = 50).normalizado()
        assertEquals(PerfilVozPersonagem.TOM_MAX, extremo.tomMeiosTons)
        assertEquals(PerfilVozPersonagem.AGUDOS_MIN, extremo.agudosDb)
        assertEquals(PerfilVozPersonagem.VELOCIDADE_MAX_PCT, extremo.velocidadePct)
        assertTrue(extremo.ativo)
        assertNotNull(extremo.resumoCurto())

        assertFalse(PerfilVozPersonagem.PADRAO.ativo)
        assertNull(PerfilVozPersonagem.PADRAO.resumoCurto())
    }

    @Test
    fun variacaoParaUsoCriaPerfisDistintosAPartirDoSegundoUso() {
        assertNull(PerfilVozPersonagem.variacaoParaUso(0))
        val v1 = PerfilVozPersonagem.variacaoParaUso(1)
        val v2 = PerfilVozPersonagem.variacaoParaUso(2)
        assertNotNull(v1)
        assertNotNull(v2)
        assertTrue(v1 != v2)
    }

    @Test
    fun storePersisteERecuperaPerfisDeTimbrePorPersonagem() {
        val store = SpeakerAttributionStore(tempFolder.newFolder("attr"))
        val textos = listOf("— Olá — disse Ford.")
        val perfil = PerfilVozPersonagem(tomMeiosTons = -2, agudosDb = 3, velocidadePct = -5)
        val result = SpeakerAttributionResult(
            speakers = listOf(
                DetectedSpeaker("character:ford", "Ford", 1, voiceId = "edge-m1", voiceProfile = perfil)
            ),
            paragraphs = listOf(
                ParagraphSpeakerSegments(0, listOf(SpeakerSegment("character:ford", "Olá")), textos[0])
            )
        )
        assertTrue(store.save("livro-guia", textos, result))
        assertTrue(store.temVozesAtribuidas("livro-guia"))
        val carregado = store.load("livro-guia", textos)
        assertNotNull(carregado)
        assertEquals(perfil, carregado!!.speakers.single().voiceProfile)
        assertEquals(mapOf("character:ford" to perfil), store.previousVoiceProfiles("livro-guia", textos))
    }

    @Test
    fun editsStorePersisteGeneroManualDoPersonagem() {
        val store = SpeakerEditsStore(tempFolder.newFolder("edits"))
        val textos = listOf("— Olá — disse Zaphod.")
        val edits = SpeakerEdits.EMPTY.withGender("character:zaphod", SpeakerGender.MALE)
        assertTrue(store.save("livro-guia", textos, edits))
        val carregado = store.load("livro-guia", textos)
        assertEquals(SpeakerGender.MALE, carregado.genders["character:zaphod"])
    }

    @Test
    fun analisadorDetectaPapeisComunsVerbosImperfectosEEnclise() {
        val paragrafos = listOf(
            "— Calma — disse-lhe Ford.",
            "— Cuidado! — gritava Arthur.",
            "— Atenção, passageiros — disse o computador.",
            "— Sistema pronto — disse uma voz.",
            "— Repito, pronto — prosseguiu a voz.",
            "— Outra cerveja? — perguntou o barman.",
            "— Olá, amigos — cantava Eddie.",
            "— Desista — disse o Sr. L. Prosser."
        )
        val resultado = OfflineSpeakerAttributor.analyze(paragrafos)
        val nomes = resultado.speakers.map { it.name }.toSet()
        assertTrue("Ford ausente: $nomes", nomes.contains("Ford"))
        assertTrue("Arthur ausente: $nomes", nomes.contains("Arthur"))
        assertTrue("O computador ausente: $nomes", nomes.contains("O computador"))
        assertTrue("A voz ausente: $nomes", nomes.contains("A voz"))
        assertTrue("O barman ausente: $nomes", nomes.contains("O barman"))
        assertTrue("Eddie ausente: $nomes", nomes.contains("Eddie"))
        assertTrue("Sr. L. Prosser ausente: $nomes", nomes.any { it.contains("Prosser") })
        // "uma voz" e "a voz" devem ser unificadas no mesmo personagem "A voz".
        val voz = resultado.speakers.first { it.name == "A voz" }
        assertEquals(2, voz.utteranceCount)
    }

    @Test
    fun analisadorSuportaMaisDeQuinzePersonagens() {
        val nomes = (1..20).map { "Personagem${'A' + it - 1}" }
        val paragrafos = nomes.map { nome -> "— Olá — disse $nome." }
        val resultado = OfflineSpeakerAttributor.analyze(paragrafos)
        assertEquals(20, resultado.speakers.size)
    }
}
