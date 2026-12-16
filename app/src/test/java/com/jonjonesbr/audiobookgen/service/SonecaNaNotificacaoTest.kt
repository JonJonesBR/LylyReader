package com.jonjonesbr.audiobookgen.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A notificação da leitura guiada mostra os minutos da soneca, arredondados para cima, e só é refeita quando eles
 * mudam: uma vez por minuto, não a cada segundo (de tela apagada, a cada segundo causava estalos na narração).
 */
class SonecaNaNotificacaoTest {

    private val umMinuto = 60_000L

    @Test fun semContagemNaoTemMinutos() {
        assertNull(SleepTimerManager.minutosRestantes(null))
    }

    @Test fun minutoCheioContaEleMesmo() {
        assertEquals(12L, SleepTimerManager.minutosRestantes(12 * umMinuto))
    }

    @Test fun segundosQueSobramArredondamParaCima() {
        assertEquals(12L, SleepTimerManager.minutosRestantes(11 * umMinuto + 1_000))
        assertEquals(1L, SleepTimerManager.minutosRestantes(1_000))
    }

    @Test fun zeroOuNegativoViraZero() {
        assertEquals(0L, SleepTimerManager.minutosRestantes(0))
        assertEquals(0L, SleepTimerManager.minutosRestantes(-5_000))
    }

    @Test fun contagemDeDezMinutosRefazANotificacaoSoDezVezesMaisOFim() {
        // A contagem anda de segundo em segundo, como no SleepTimerManager; conta quantas vezes o valor mudaria.
        val valores = (10 * umMinuto downTo 0L step 1_000L).map { SleepTimerManager.minutosRestantes(it) }
        val mudancas = valores.zipWithNext().count { (antes, depois) -> antes != depois }

        assertEquals(10, mudancas)
    }
}
