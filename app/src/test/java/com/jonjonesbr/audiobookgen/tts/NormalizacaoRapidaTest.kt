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
    fun dialogosComTravessaoEMeiaRiscaEHifenPassamComParidade() {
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
        assertEquals(
            "Pausa com meia-risca — aqui.",
            NormalizacaoRapida.tentarNormalizar("Pausa com meia-risca – aqui.", semTravessoes = false)
        )
        assertEquals(
            "Pausa com meia-risca, aqui.",
            NormalizacaoRapida.tentarNormalizar("Pausa com meia-risca – aqui.", semTravessoes = true)
        )
        assertEquals(
            "Ele disse - não vou.",
            NormalizacaoRapida.tentarNormalizar("Ele disse - não vou.", semTravessoes = false)
        )
        assertEquals(
            "Ele disse, não vou.",
            NormalizacaoRapida.tentarNormalizar("Ele disse - não vou.", semTravessoes = true)
        )
        assertEquals(
            "- Começa com hífen.",
            NormalizacaoRapida.tentarNormalizar("- Começa com hífen.", semTravessoes = false)
        )
        assertEquals(
            "Começa com hífen.",
            NormalizacaoRapida.tentarNormalizar("- Começa com hífen.", semTravessoes = true)
        )
        assertEquals(
            "Ele disse: Vamos!",
            NormalizacaoRapida.tentarNormalizar("Ele disse: - Vamos!", semTravessoes = true)
        )
    }

    @Test
    fun quebrasDeLinhaReticenciasInvisiveisEParentesesPassamComParidade() {
        assertEquals(
            "Palavra cominvisível.",
            NormalizacaoRapida.tentarNormalizar("Palavra com\u00adinvisível.", semTravessoes = false)
        )
        assertEquals(
            "Texto limpo.",
            NormalizacaoRapida.tentarNormalizar("\ufeffTexto\u200b limpo.", semTravessoes = true)
        )
        assertEquals(
            "",
            NormalizacaoRapida.tentarNormalizar("\u200b ", semTravessoes = false)
        )
        assertEquals(
            "Primeira linha Segunda linha.",
            NormalizacaoRapida.tentarNormalizar("Primeira linha\nSegunda linha.", semTravessoes = false)
        )
        assertEquals(
            "A palavra inteira ficou aqui.",
            NormalizacaoRapida.tentarNormalizar("A pala-\nvra inteira ficou aqui.", semTravessoes = false)
        )
        assertEquals(
            "Primeira frase. Segunda frase.",
            NormalizacaoRapida.tentarNormalizar("Primeira frase.\n— Segunda frase.", semTravessoes = true)
        )
        assertEquals(
            "Era uma vez. fim.",
            NormalizacaoRapida.tentarNormalizar("Era uma vez... fim.", semTravessoes = false)
        )
        assertEquals(
            "Ele parou… disse ela.",
            NormalizacaoRapida.tentarNormalizar("Ele parou… — disse ela.", semTravessoes = true)
        )
        assertEquals(
            "Era uma casa (muito antiga) na colina.",
            NormalizacaoRapida.tentarNormalizar("Era uma casa (muito antiga) na colina.", semTravessoes = false)
        )
        assertEquals(
            "Era uma casa, muito antiga, na colina.",
            NormalizacaoRapida.tentarNormalizar("Era uma casa (muito antiga) na colina.", semTravessoes = true)
        )
        assertEquals(
            "Nota importante, veja depois.",
            NormalizacaoRapida.tentarNormalizar("(Nota importante) veja depois.", semTravessoes = true)
        )
        assertEquals(
            "Ele saiu, cansado.",
            NormalizacaoRapida.tentarNormalizar("Ele saiu [cansado].", semTravessoes = true)
        )
    }

    @Test
    fun abreviacoesComunsPtEEnEPronomeInglesPassamComParidade() {
        assertEquals(
            "doutor Silva chegou cedo.",
            NormalizacaoRapida.tentarNormalizar("Dr. Silva chegou cedo.", semTravessoes = false, idioma = "pt-BR")
        )
        assertEquals(
            "O senhor João e a professora Ana saíram.",
            NormalizacaoRapida.tentarNormalizar(
                "O Sr. João e a Profa. Ana saíram.",
                semTravessoes = true,
                idioma = "pt"
            )
        )
        assertEquals(
            "A praça central e a avenida larga.",
            NormalizacaoRapida.tentarNormalizar("A Pça. central e a Av. larga.", semTravessoes = false, idioma = "pt")
        )
        assertEquals(
            "Tudo etcetera acabou.",
            NormalizacaoRapida.tentarNormalizar("Tudo etc. acabou.", semTravessoes = false, idioma = "pt")
        )
        assertEquals(
            "Frutas, legumes, etcetera.",
            NormalizacaoRapida.tentarNormalizar("Frutas, legumes, etc.", semTravessoes = false, idioma = "pt")
        )
        assertEquals(
            "Frutas, etcetera. Depois veio o café.",
            NormalizacaoRapida.tentarNormalizar(
                "Frutas, etc. Depois veio o café.",
                semTravessoes = false,
                idioma = "pt"
            )
        )
        assertEquals(
            "O capitão Nemo observou o mar.",
            NormalizacaoRapida.tentarNormalizar("O Cap. Nemo observou o mar.", semTravessoes = false, idioma = "pt")
        )
        assertEquals(
            "I went home early.",
            NormalizacaoRapida.tentarNormalizar("I went home early.", semTravessoes = false, idioma = "en-US")
        )
        assertEquals(
            "Then I told mister Holmes and doctor Watson.",
            NormalizacaoRapida.tentarNormalizar(
                "Then I told Mr. Holmes and Dr. Watson.",
                semTravessoes = false,
                idioma = "en"
            )
        )
        assertEquals(
            "Good versus evil in saint Albans.",
            NormalizacaoRapida.tentarNormalizar("Good vs. evil in St. Albans.", semTravessoes = true, idioma = "en")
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
    fun casosComplexosContinuamCaindoNoPython() {
        val exigirSempre = listOf(
            "Ele tem 42 anos.",
            "Use ½ xícara.",
            "Reserve ⅔ da massa.",
            "Ele mora na R. das Flores.",
            "A sigla NASA apareceu.",
            "PRÓLOGO",
            "O rei Luís V reinou.",
            "I went home early.",
            "Visite www.exemplo.org hoje.",
            "Envie para teste@exemplo.com.",
            "Preço: R$ dez.",
            "Tom & Jerry.",
            "O A casa.",
            "Quebra com -- dois hífens.",
            "---",
            "- - -",
            "Texto com.. dois pontos.",
            "Texto com.... quatro pontos.",
            "Capítulo I chegou."
        )
        for (texto in exigirSempre) {
            assertNull("Devia delegar ao Python: $texto", NormalizacaoRapida.tentarNormalizar(texto, false))
            assertNull(
                "Devia delegar ao Python (semTravessoes): $texto",
                NormalizacaoRapida.tentarNormalizar(texto, true)
            )
        }
        assertNull(
            "Chapter I em inglês deve delegar ao Python",
            NormalizacaoRapida.tentarNormalizar("Chapter I begins now.", semTravessoes = false, idioma = "en")
        )
        assertNull(
            "Abreviação inglesa em PT deve delegar ao Python",
            NormalizacaoRapida.tentarNormalizar("Falou com Mr. Smith.", semTravessoes = false, idioma = "pt")
        )
    }
}
