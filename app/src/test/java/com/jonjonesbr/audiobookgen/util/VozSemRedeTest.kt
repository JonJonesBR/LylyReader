package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VozSemRedeTest {

    private fun voz(
        id: String,
        idioma: String,
        precisaBaixar: Boolean = false,
        precisaInternet: Boolean = false,
        qualidade: Int = 0,
        generica: Boolean = false,
    ) = VoiceOption(
        id = id,
        name = id,
        language = idioma,
        isMale = false,
        engine = "android",
        precisaBaixarNoSistema = precisaBaixar,
        precisaInternet = precisaInternet,
        qualidade = qualidade,
        isGenerico = generica,
    )

    @Test
    fun ignoraVozesQuePrecisamBaixarOuDeInternet() {
        val vozes = listOf(
            voz("baixar", "pt-BR", precisaBaixar = true, qualidade = 9),
            voz("rede", "pt-BR", precisaInternet = true, qualidade = 9),
            voz("pronta", "pt-BR", qualidade = 1),
        )
        assertEquals("pronta", vozSemRede(vozes, listOf("pt-BR"))?.id)
    }

    @Test
    fun preferIdiomaDoLivroAoDoApp() {
        val vozes = listOf(
            voz("ingles", "en-US", qualidade = 9),
            voz("portugues", "pt-BR", qualidade = 1),
        )
        assertEquals("portugues", vozSemRede(vozes, listOf("pt-BR", "en-US"))?.id)
    }

    @Test
    fun usaIdiomaDoAppQuandoLivroNaoTemVoz() {
        val vozes = listOf(
            voz("frances", "fr-FR", qualidade = 9),
            voz("ingles", "en-US", qualidade = 1),
        )
        assertEquals("ingles", vozSemRede(vozes, listOf("pt-BR", "en-US"))?.id)
    }

    @Test
    fun dentroDoIdiomaPreferMesmaRegiao() {
        val vozes = listOf(
            voz("portugal", "pt-PT", qualidade = 9),
            voz("brasil", "pt-BR", qualidade = 1),
        )
        assertEquals("brasil", vozSemRede(vozes, listOf("pt-BR"))?.id)
    }

    @Test
    fun dentroDaMesmaRegiaoPrefereMaiorQualidade() {
        val vozes = listOf(
            voz("baixa", "pt-BR", qualidade = 1),
            voz("alta", "pt-BR", qualidade = 3),
        )
        assertEquals("alta", vozSemRede(vozes, listOf("pt-BR"))?.id)
    }

    @Test
    fun vozGenericaSoQuandoNaoHaOutraDoIdioma() {
        val generica = voz("generica", "pt-BR", qualidade = 9, generica = true)
        assertEquals("pt", vozSemRede(listOf(generica, voz("pt", "pt-PT")), listOf("pt-BR"))?.id)
        assertEquals("generica", vozSemRede(listOf(generica), listOf("pt-BR"))?.id)
    }

    @Test
    fun semVozDeNenhumDosIdiomasDevolveNulo() {
        val vozes = listOf(voz("ingles", "en-US"))
        assertNull(vozSemRede(vozes, listOf("pt-BR", "es-ES")))
    }

    @Test
    fun idiomaVazioNaoCasaComVozSemIdioma() {
        val vozes = listOf(voz("sem-idioma", ""))
        assertNull(vozSemRede(vozes, listOf("")))
    }
}
