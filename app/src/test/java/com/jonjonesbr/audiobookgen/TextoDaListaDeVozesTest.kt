package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.TextoDaListaDeVozes
import com.jonjonesbr.audiobookgen.util.VoiceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextoDaListaDeVozesTest {

    @Test fun tiraOMotorDoNomeQuandoEleVaiNaLinhaDeDetalhe() {
        assertEquals("Jeff", TextoDaListaDeVozes.nomeSemMotor("Jeff (Piper media)", "Piper"))
        assertEquals("F1 PT", TextoDaListaDeVozes.nomeSemMotor("F1 PT (Supertonic 3)", "Supertonic"))
    }

    @Test fun mantemParentesesQueNaoSaoOMotor() {
        assertEquals("Português (MMS)", TextoDaListaDeVozes.nomeSemMotor("Português (MMS)", "Kokoro"))
        assertEquals("Dora", TextoDaListaDeVozes.nomeSemMotor("Dora", "Kokoro"))
    }

    @Test fun semMotorOuComMotorVazioONomeNaoMuda() {
        assertEquals("Jeff (Piper media)", TextoDaListaDeVozes.nomeSemMotor("Jeff (Piper media)", ""))
        assertEquals("Jeff (Piper media)", TextoDaListaDeVozes.nomeSemMotor("Jeff (Piper media)", "  "))
    }

    @Test fun numeraCadaVozDentroDoSeuIdioma() {
        val numeros = TextoDaListaDeVozes.numeroPorIdioma(listOf("pt-BR", "en-US", "pt-BR", "pt-BR", "en-US"))
        assertEquals(listOf(1, 1, 2, 3, 2), numeros)
    }

    @Test fun listaVaziaNaoTemNumeros() {
        assertEquals(emptyList<Int>(), TextoDaListaDeVozes.numeroPorIdioma(emptyList()))
    }

    @Test fun linhaDeDetalheJuntaSoAsPartesPreenchidas() {
        assertEquals(
            "pt-BR · Edge · feminina · precisa de internet",
            TextoDaListaDeVozes.linhaDeDetalhe("pt-BR", "Edge", "feminina", "precisa de internet", null),
        )
        assertEquals(
            "Piper · offline",
            TextoDaListaDeVozes.linhaDeDetalhe(null, "Piper", null, "offline", "  "),
        )
    }

    @Test fun buscaIgnoraAcentosECruzaNomeComMotor() {
        assertTrue(TextoDaListaDeVozes.correspondeBusca("livia haple", "Lívia", "Tiny-Voca Haple", "Português"))
        assertTrue(TextoDaListaDeVozes.correspondeBusca("juliana pico", "Juliana", "Kitten Pico", "Português"))
        assertTrue(TextoDaListaDeVozes.correspondeBusca("antonio edge", "Antônio", "Edge", "Português"))
        assertFalse(TextoDaListaDeVozes.correspondeBusca("juliana nano", "Juliana", "Kitten Pico", "Português"))
        assertTrue(TextoDaListaDeVozes.correspondeBusca("   ", "Clara", "Supertonic"))
    }

    @Test fun rotuloDoMotorSeparaOsDoisPacotesDoPhonon() {
        fun rotulo(id: String) = TextoDaListaDeVozes.rotuloDoMotor(
            VoiceOption(id, "Isadora", "pt-BR", isMale = false, engine = "phonon"), "Importada"
        )
        assertEquals("Phonon", rotulo("phonon-ptbr-isadora"))
        assertEquals("Phonon PT", rotulo("phonon-pt-isadora"))
    }

    @Test fun rotuloDoMotorDistingueKittenETinyVoca() {
        assertEquals(
            "Kitten Pico",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("kitten-pico-pt-juliana", "Juliana", "pt-BR", false, "kokoro"),
                "Importada"
            )
        )
        assertEquals(
            "Kitten Nano",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("kitten-nano-pt-juliana", "Juliana", "pt-BR", false, "kokoro"),
                "Importada"
            )
        )
        assertEquals(
            "Tiny-Voca Haple",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("tinyvoca-haple-f", "Lívia", "pt-BR", false, "kokoro"),
                "Importada"
            )
        )
        assertEquals(
            "Tiny-Voca SemFence",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("tinyvoca-semfence-m", "Bruno", "pt-BR", true, "kokoro"),
                "Importada"
            )
        )
        assertEquals(
            "Supertonic 2",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("supertonic-f1-pt", "Clara", "pt-BR", false, "onnx"),
                "Importada"
            )
        )
        assertEquals(
            "Supertonic 3",
            TextoDaListaDeVozes.rotuloDoMotor(
                VoiceOption("supertonic-v3-f1-pt", "Letícia", "pt-BR", false, "onnx"),
                "Importada"
            )
        )
    }
}
