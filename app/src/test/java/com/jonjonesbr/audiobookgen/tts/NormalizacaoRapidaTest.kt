package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NormalizacaoRapidaTest {

    @Test
    fun prosaSimplesPassaNoCaminhoRapidoComSaidaIdenticaAoPython() {
        assertEquals(
            "Era uma vez uma casa bonita.",
            NormalizacaoRapida.tentarNormalizar("Era uma vez uma casa bonita.", semTravessoes = false)
        )
        assertEquals(
            "A casa era grande. O jardim também.",
            NormalizacaoRapida.tentarNormalizar("A casa era grande. O jardim também.", semTravessoes = true)
        )
        assertEquals(
            "Ela disse-lhe que não queria ir.",
            NormalizacaoRapida.tentarNormalizar("Ela disse-lhe que não queria ir.", semTravessoes = true)
        )
        assertEquals(
            "\"Bom dia\", disse ela.",
            NormalizacaoRapida.tentarNormalizar("“Bom dia”, disse ela.", semTravessoes = false)
        )
        assertEquals(
            "\"Bom dia!\" exclamou ela.",
            NormalizacaoRapida.tentarNormalizar("“Bom dia!” exclamou ela.", semTravessoes = false)
        )
        assertEquals(
            "O texto tem espaços extras, sim.",
            NormalizacaoRapida.tentarNormalizar("O texto tem   espaços  extras , sim.", semTravessoes = false)
        )
        assertEquals(
            "Palavra colada.",
            NormalizacaoRapida.tentarNormalizar("Palavra\u00a0colada.", semTravessoes = false)
        )
        assertEquals(
            "Ele sorriu; depois saiu!",
            NormalizacaoRapida.tentarNormalizar("Ele sorriu;depois saiu!", semTravessoes = false)
        )
    }

    @Test
    fun dialogosComTravessaoPassamComParidade() {
        assertEquals(
            "— Olá — disse ela.",
            NormalizacaoRapida.tentarNormalizar("— Olá — disse ela.", semTravessoes = false)
        )
        assertEquals(
            "Olá, disse ela.",
            NormalizacaoRapida.tentarNormalizar("— Olá — disse ela.", semTravessoes = true)
        )
        assertEquals(
            "Olá! disse ela.",
            NormalizacaoRapida.tentarNormalizar("— Olá! — disse ela.", semTravessoes = true)
        )
        assertEquals(
            "Sim, claro, respondeu Maria.",
            NormalizacaoRapida.tentarNormalizar("— Sim, claro — respondeu Maria.", semTravessoes = true)
        )
        assertEquals(
            "O sol nasceu, e o vento parou.",
            NormalizacaoRapida.tentarNormalizar("O sol nasceu — e o vento parou.", semTravessoes = true)
        )
    }

    @Test
    fun pontuacaoDaFalaFicaJuntaSemVirgulaExtra() {
        assertEquals(
            "O quê?! perguntou ele.",
            NormalizacaoRapida.tentarNormalizar("— O quê?! — perguntou ele.", semTravessoes = true)
        )
        assertEquals(
            "\"Pare!\" gritou Ana.",
            NormalizacaoRapida.tentarNormalizar("“Pare!” — gritou Ana.", semTravessoes = true)
        )
        assertEquals(
            "Ela disse: \"Sério?!\" Depois saiu.",
            NormalizacaoRapida.tentarNormalizar("Ela disse:“Sério?!” Depois saiu.", semTravessoes = false)
        )
        assertEquals(
            "Sério?! Então vamos!",
            NormalizacaoRapida.tentarNormalizar("Sério?!Então vamos!", semTravessoes = true)
        )
    }

    @Test
    fun textoVazioOuSoEspacosRetornaSemAcionarPython() {
        assertEquals("", NormalizacaoRapida.tentarNormalizar("", semTravessoes = false))
        assertEquals("   ", NormalizacaoRapida.tentarNormalizar("   ", semTravessoes = true))
    }

    @Test
    fun casosComplexosCaemNoPython() {
        val exigirSempre = listOf(
            "Ele tem 42 anos.",
            "Use ½ xícara.",
            "Reserve ⅔ da massa.",
            "Dr. Silva chegou cedo.",
            "O Sr. João saiu.",
            "Tudo etc. acabou.",
            "Ele mora na R. das Flores.",
            "A sigla NASA apareceu.",
            "PRÓLOGO",
            "O rei Luís V reinou.",
            "I went home early.",
            "Visite www.exemplo.org hoje.",
            "Envie para teste@exemplo.com.",
            "Preço: R$ dez.",
            "Tom & Jerry.",
            "Era uma vez... fim.",
            "Primeira linha\nSegunda linha.",
            "Ele disse - não vou.",
            "- Começa com hífen.",
            "O A casa.",
            "Pausa com meia-risca – aqui.",
            "Palavra com\u00adinvisível."
        )
        for (texto in exigirSempre) {
            assertNull("Devia delegar ao Python: $texto", NormalizacaoRapida.tentarNormalizar(texto, false))
            assertNull(
                "Devia delegar ao Python (semTravessoes): $texto",
                NormalizacaoRapida.tentarNormalizar(texto, true)
            )
        }
    }

    @Test
    fun parentesesPassamQuandoSemTravessoesFalsoECaemNoPythonQuandoVerdadeiro() {
        val texto = "Era uma casa (muito antiga) na colina."
        assertEquals(texto, NormalizacaoRapida.tentarNormalizar(texto, semTravessoes = false))
        assertNull(NormalizacaoRapida.tentarNormalizar(texto, semTravessoes = true))
    }
}
