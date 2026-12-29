package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetElencoJsonTest {

    @Test
    fun exportarEImportarPreservaVozEPerfilPorNomeSemAcento() {
        val origem = listOf(
            DetectedSpeaker(
                id = "jose",
                name = "José",
                utteranceCount = 12,
                voiceId = "supertonic-m1",
                voiceProfile = PerfilVozPersonagem(tomMeiosTons = -2, agudosDb = 3, velocidadePct = -5)
            ),
            DetectedSpeaker(
                id = "ana",
                name = "Ana",
                utteranceCount = 5,
                voiceId = null,
                voiceProfile = null
            )
        )
        assertTrue(PresetElencoJson.temConfiguracaoExportavel(origem))
        val json = PresetElencoJson.exportar(origem)
        assertTrue(json.contains("\"tipo\": \"lylyreader_elenco\""))
        assertFalse(json.contains("\"Ana\""))

        val destino = listOf(
            DetectedSpeaker(id = "personagem_1", name = "  jose  ", utteranceCount = 8),
            DetectedSpeaker(id = "outro", name = "Carlos", utteranceCount = 3)
        )
        val res = PresetElencoJson.importar(json, destino) { it == "supertonic-m1" }.getOrThrow()

        assertEquals(1, res.aplicados)
        assertTrue(res.vozesIgnoradas.isEmpty())
        assertEquals(0, res.naoEncontrados)
        assertEquals("supertonic-m1", res.speakersAtualizados[0].voiceId)
        assertEquals(
            PerfilVozPersonagem(tomMeiosTons = -2, agudosDb = 3, velocidadePct = -5),
            res.speakersAtualizados[0].voiceProfile
        )
        assertNull(res.speakersAtualizados[1].voiceId)
    }

    @Test
    fun ignoraVozesAusentesNoAparelhoERegistraAviso() {
        val json = """
            {
              "versao": 1,
              "tipo": "lylyreader_elenco",
              "personagens": [
                {"id": "maria", "nome": "Maria", "voz": "pocket-custom-inexistente"},
                {"id": "joao", "nome": "João", "voz": "supertonic-m2", "tom_meios_tons": 99, "velocidade_pct": -99}
              ]
            }
        """.trimIndent()
        val atuais = listOf(
            DetectedSpeaker(id = "maria", name = "Maria", utteranceCount = 4, voiceId = "supertonic-f1"),
            DetectedSpeaker(id = "joao", name = "João", utteranceCount = 6)
        )
        val res = PresetElencoJson.importar(json, atuais) { it == "supertonic-m2" }.getOrThrow()

        assertEquals(1, res.aplicados)
        assertEquals(listOf("pocket-custom-inexistente"), res.vozesIgnoradas)
        assertEquals("supertonic-f1", res.speakersAtualizados[0].voiceId)
        assertEquals("supertonic-m2", res.speakersAtualizados[1].voiceId)
        assertEquals(
            PerfilVozPersonagem(
                tomMeiosTons = PerfilVozPersonagem.TOM_MAX,
                agudosDb = 0,
                velocidadePct = PerfilVozPersonagem.VELOCIDADE_MIN_PCT
            ),
            res.speakersAtualizados[1].voiceProfile
        )

        val alteracoes = PresetElencoJson.alteracoesAplicadas(atuais, res.speakersAtualizados)
        assertEquals(setOf("joao"), alteracoes.keys)
    }

    @Test
    fun rejeitaEsquemaOuVersaoInvalida() {
        val tipoErrado = """{"versao": 1, "tipo": "outro", "personagens": []}"""
        val versaoErrada = """{"versao": 99, "tipo": "lylyreader_elenco", "personagens": []}"""
        val semLista = """{"versao": 1, "tipo": "lylyreader_elenco"}"""
        val quebrado = "{invalido"

        assertTrue(PresetElencoJson.ler(tipoErrado).isFailure)
        assertTrue(PresetElencoJson.ler(versaoErrada).isFailure)
        assertTrue(PresetElencoJson.ler(semLista).isFailure)
        assertTrue(PresetElencoJson.ler(quebrado).isFailure)
    }

    @Test
    fun contaPersonagensNaoEncontradosESemConfiguracaoExportavel() {
        val vazios = listOf(DetectedSpeaker(id = "a", name = "Alice", utteranceCount = 2))
        assertFalse(PresetElencoJson.temConfiguracaoExportavel(vazios))

        val json = """
            {
              "versao": 1,
              "tipo": "lylyreader_elenco",
              "personagens": [
                {"nome": "Fantasma", "voz": "supertonic-f1"}
              ]
            }
        """.trimIndent()
        val res = PresetElencoJson.importar(json, vazios) { true }.getOrThrow()
        assertEquals(0, res.aplicados)
        assertEquals(1, res.naoEncontrados)
        assertTrue(res.vozesIgnoradas.isEmpty())
    }
}
