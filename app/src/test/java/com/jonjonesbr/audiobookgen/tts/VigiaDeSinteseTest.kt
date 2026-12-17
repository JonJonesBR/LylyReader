package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VigiaDeSinteseTest {
    @Test fun nuncaEncerraOProcessoPrincipalOuDesconhecido() {
        assertFalse(processoDeVoz("app", "app"))
        assertFalse(processoDeVoz("app", "app:outro"))
        assertFalse(processoDeVoz("app", "outro:sherpa"))
        assertTrue(processoDeVoz("app", "app:sherpa"))
    }

    @Test fun terminarUmaChamadaNaoDesarmaOutra() {
        val primeira = PrazoDeSintese()
        val segunda = PrazoDeSintese()
        primeira.terminar()
        assertFalse(primeira.vencer())
        assertTrue(segunda.vencer())
        assertFalse(segunda.vencer())
    }

    @Test fun destruicaoEsperaUltimaSintese() {
        val liberado = CountDownLatch(1)
        val modelo = ModeloOcioso { liberado.countDown() }
        modelo.iniciar()
        modelo.iniciar()
        modelo.encerrar()
        modelo.terminar()
        assertFalse(liberado.await(50, TimeUnit.MILLISECONDS))
        modelo.terminar()
        assertTrue(liberado.await(5, TimeUnit.SECONDS))
    }
}
