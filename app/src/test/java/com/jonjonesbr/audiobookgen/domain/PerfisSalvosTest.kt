package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PerfisSalvosTest {
    @Test fun aparenciaPreservaLeituraAtual() {
        val perfil = ReaderUiState(tema = TemaLeitura.SEPIA, tamanhoFonte = 21f, margemNivel = 2)
        val livro = ReaderUiState(progressPct = 42f, selecaoInicio = 3)
        assertEquals(perfil.copy(progressPct = 42f, selecaoInicio = 3), livro.comAparencia(perfil.salvarAparencia()))
    }

    @Test fun mantemTimbreEVelocidade() {
        val perfil = PerfilNarracao(PerfilAudioLivro(tomMeiosTons = 2, agudosDb = -8), 1.25f)
        assertEquals(perfil, PerfilNarracao.ler(perfil.salvar()))
    }
}
