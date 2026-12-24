package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RotaDoAtalhoTest {
    @Test
    fun `continuar lendo com livro recente abre o leitor do livro`() {
        assertEquals(
            RotaDoAtalho.LEITOR_DO_RECENTE,
            rotaDoAtalho(AtalhoDoIcone.CONTINUAR, temLivroRecente = true, onboardingFeito = true),
        )
    }

    @Test
    fun `continuar lendo sem livro recente abre a biblioteca`() {
        assertEquals(
            RotaDoAtalho.BIBLIOTECA,
            rotaDoAtalho(AtalhoDoIcone.CONTINUAR, temLivroRecente = false, onboardingFeito = true),
        )
    }

    @Test
    fun `meus audiobooks abre a lista de audiobooks`() {
        assertEquals(
            RotaDoAtalho.BIBLIOTECA_AUDIOBOOKS,
            rotaDoAtalho(AtalhoDoIcone.AUDIOBOOKS, temLivroRecente = true, onboardingFeito = true),
        )
    }

    @Test
    fun `buscar livros abre a busca`() {
        assertEquals(
            RotaDoAtalho.BUSCAR_LIVROS,
            rotaDoAtalho(AtalhoDoIcone.BUSCAR, temLivroRecente = false, onboardingFeito = true),
        )
    }

    @Test
    fun `primeira execucao sem onboarding segue para a biblioteca, que mostra o onboarding`() {
        assertEquals(
            RotaDoAtalho.BIBLIOTECA,
            rotaDoAtalho(AtalhoDoIcone.CONTINUAR, temLivroRecente = true, onboardingFeito = false),
        )
        assertEquals(
            RotaDoAtalho.BIBLIOTECA,
            rotaDoAtalho(AtalhoDoIcone.BUSCAR, temLivroRecente = false, onboardingFeito = false),
        )
    }

    @Test
    fun `toque normal no icone, sem atalho, abre a biblioteca`() {
        assertEquals(
            RotaDoAtalho.BIBLIOTECA,
            rotaDoAtalho(null, temLivroRecente = true, onboardingFeito = true),
        )
    }

    @Test
    fun `id de atalho conhecido vira o atalho e id desconhecido ou ausente vira nulo`() {
        assertEquals(AtalhoDoIcone.CONTINUAR, atalhoDoId("continuar"))
        assertEquals(AtalhoDoIcone.AUDIOBOOKS, atalhoDoId("audiobooks"))
        assertEquals(AtalhoDoIcone.BUSCAR, atalhoDoId("buscar"))
        assertNull(atalhoDoId("outro"))
        assertNull(atalhoDoId(null))
    }

    @Test
    fun `chave de publicacao muda com a versao ou com o idioma`() {
        val chave = chaveDosAtalhos(versao = 100, idioma = "pt-BR")
        assertEquals(chave, chaveDosAtalhos(versao = 100, idioma = "pt-BR"))
        assertTrue(chave != chaveDosAtalhos(versao = 101, idioma = "pt-BR"))
        assertTrue(chave != chaveDosAtalhos(versao = 100, idioma = "en"))
    }
}
