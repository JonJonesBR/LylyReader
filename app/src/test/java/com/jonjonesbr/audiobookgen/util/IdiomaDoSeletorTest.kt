package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Test

class IdiomaDoSeletorTest {
    @Test fun recomendaIdiomaDoTextoMesmoComInterfaceEmIngles() {
        val vozes = listOf(voz("pt-BR"), voz("en-US"), voz("es-ES"))
        fun recomendar(texto: String) = IdiomaDoSeletor.resolver(
            vozes, LanguageDetector.idiomaParaVoz(texto), "es-ES", "en-US"
        )
        assertEquals("pt-BR", recomendar("Na manhã de domingo, a menina e o menino não foram à praia."))
        assertEquals("en-US", recomendar("The book is on the table and it is open."))
        assertEquals("es-ES", LanguageDetector.idiomaParaVoz("El libro y la casa de su hermano."))
    }

    @Test fun amostraAmbiguaOuCurtaMantemIdiomaDaVoz() {
        val vozes = listOf(voz("pt-BR"), voz("en-US"), voz("es-ES"))
        for (texto in listOf("de que", "The", "2026", "")) {
            val idioma = LanguageDetector.idiomaParaVoz(texto)
            assertEquals("es-ES", IdiomaDoSeletor.resolver(vozes, idioma, "es-ES", "en-US"))
        }
        assertEquals("pt-BR", LanguageDetector.detectLanguage("de que"))
    }

    private fun voz(idioma: String, generica: Boolean = false) =
        VoiceOption(idioma, idioma, idioma, false, "edge", isGenerico = generica)

    @Test fun livroTemPrioridadeQuandoHaVozes() {
        val vozes = listOf(voz("pt-BR"), voz("en-US"), voz("es-ES"))
        assertEquals("es-ES", IdiomaDoSeletor.resolver(vozes, "es-ES", "en-US", "pt-BR"))
    }

    @Test fun usaVozDoLivroQuandoIdiomaDoLivroNaoTemVozes() {
        val vozes = listOf(voz("pt-BR"), voz("en-US"), voz("multilingual"))
        assertEquals("en-US", IdiomaDoSeletor.resolver(vozes, "es-ES", "en-US", "pt-BR"))
    }

    @Test fun usaInterfaceSemIdiomaUtilDoLivro() {
        val vozes = listOf(voz("pt-BR"), voz("en-US", generica = true))
        assertEquals("pt-BR", IdiomaDoSeletor.resolver(vozes, null, "en-US", "pt-BR"))
        assertEquals("pt-BR", IdiomaDoSeletor.resolver(emptyList(), null, null, "pt-BR"))
    }
}
