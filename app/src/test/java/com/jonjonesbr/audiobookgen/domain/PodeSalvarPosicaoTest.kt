package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodeSalvarPosicaoTest {

    @Test
    fun `não grava antes de restaurar a posição salva`() {
        assertFalse(RegraDaRolagemDoLeitor.podeSalvarPosicao(false, -1))
    }

    @Test
    fun `grava depois de restaurar ou com a leitura guiada ativa`() {
        assertTrue(RegraDaRolagemDoLeitor.podeSalvarPosicao(true, -1))
        assertTrue(RegraDaRolagemDoLeitor.podeSalvarPosicao(false, 3))
    }
}
