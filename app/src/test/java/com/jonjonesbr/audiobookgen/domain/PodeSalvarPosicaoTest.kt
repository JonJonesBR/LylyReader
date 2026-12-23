package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodeSalvarPosicaoTest {

    @Test
    fun `não grava antes de restaurar a posição salva`() {
        assertFalse(podeSalvarPosicao(false, -1))
    }

    @Test
    fun `grava depois de restaurar ou com a leitura guiada ativa`() {
        assertTrue(podeSalvarPosicao(true, -1))
        assertTrue(podeSalvarPosicao(false, 3))
    }
}
