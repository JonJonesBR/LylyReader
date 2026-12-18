package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.MargensV3
import com.jonjonesbr.audiobookgen.domain.NarracaoV3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortuguesV3Test {
    private val voz = "supertonic-v3-f1"
    private val perfil = NarracaoV3()
    private val primeira = "No fim da tarde a gente decidiu voltar para casa pela ponte antiga " +
        "assim que a chuva parou de bater nas janelas da estação."
    private val segunda = "Naquela noite a gente seguiu pela estrada de terra em direção à cidade " +
        "sem perceber a tempestade se formando atrás da montanha."

    @Test fun reproduzOsDoisCortesDaAmostra() {
        for ((frase, fim) in listOf(primeira to "antiga", segunda to "cidade")) {
            val partes = PlanoSupertonic(frase, voz, perfil).partes()
            assertEquals(2, partes.size)
            assertEquals(frase, partes.joinToString(" ") { it.texto })
            assertTrue(partes.first().texto.endsWith(fim))
            assertTrue(partes.first().textoParaSintese.endsWith(","))
            assertTrue(partes.first().textoParaSintese.contains("gênti"))
            assertEquals(MargensV3(null, 140), partes.first().margens)
            assertEquals(MargensV3(140, null), partes.last().margens)
            assertTrue(frase.startsWith(partes.last().texto, partes.last().charsAcumulados))
        }
    }

    @Test fun trocaApenasPalavrasInteiras() {
        assertEquals(
            "Gênti, nôiti, frênti, tárdi, cidádi, pônti! agente tardemente Cidade2",
            PortuguesV3.pronunciar("Gente, noite, frente, tarde, cidade, ponte! agente tardemente Cidade2")
        )
    }

    @Test fun modoOriginalOutrosIdiomasEVersoesPreservamEntrada() {
        val ingles = "The people in the city are at the front of the theater."
        for (plano in listOf(
            PlanoSupertonic(primeira, voz, perfil.copy(brasileira = false)),
            PlanoSupertonic(primeira, "supertonic-f1", perfil),
            PlanoSupertonic(ingles, voz, perfil)
        )) {
            assertEquals(plano.chave, plano.partes().single().textoParaSintese)
        }
    }

    @Test fun vozComIdiomaFixoNaoForcaPronunciaEmOutrasLinguas() {
        val fixa = "supertonic-v3-f2-pt"
        val espanhol = "La gente de la ciudad llegó por la tarde."
        val texto = "A gente chegou à cidade no fim da tarde."
        val original = PlanoSupertonic(espanhol, fixa, perfil)
        assertEquals(espanhol, original.chave)
        assertEquals(espanhol, original.partes().single().textoParaSintese)
        assertEquals("A gênti chegou à cidádi no fim da tárdi.",
            PlanoSupertonic(texto, fixa, perfil).partes().single().textoParaSintese)
    }

    @Test fun contextoEPausaAlteramAsUnidadesEAsChaves() {
        val curto = perfil.copy(contexto = 70, pausaMs = 40)
        val texto = "No fim da tarde a gente decidiu voltar para casa pela ponte antiga assim que a chuva parou."
        val padrao = PlanoSupertonic(texto, voz, perfil)
        val novo = PlanoSupertonic(texto, voz, curto)
        assertEquals(1, padrao.partes().size)
        assertNotEquals(padrao.chave, novo.chave)
        assertEquals(2, novo.partes().size)
        assertEquals(20, novo.partes().first().margens?.fimMs)
        val bordas = listOf(MargensV3(null, 20), MargensV3(20, null), MargensV3(140, null), null)
        assertEquals(4, bordas.map { AcabamentoAudio.modoNaLeitura(it).sufixo }.distinct().size)
    }

    @Test fun preservaPontuacaoESilencioExterno() {
        val partes = PortuguesV3.dividir(primeira.replace("antiga ", "antiga, "), perfil)
        assertEquals(2, partes.size)
        partes.forEach { assertNull(it.margens) }
        val pcm = ShortArray(500) + ShortArray(200) { 5000 } + ShortArray(500)
        val uniao = MargensV3(140, 140)
        assertEquals(480, AcabamentoAudio.aparar(pcm, 1, 1000, uniao).size)
        assertEquals(340, AcabamentoAudio.aparar(pcm, 1, 1000).size)
        assertEquals(240, AcabamentoAudio.aparar(pcm, 1, 1000, MargensV3(20, 20)).size)
        assertEquals(400, AcabamentoAudio.aparar(pcm, 1, 1000, MargensV3(null, 140)).size)
        assertEquals(1000, PortuguesV3.recorte(ShortArray(1000), 1000, uniao).count())
    }
}
