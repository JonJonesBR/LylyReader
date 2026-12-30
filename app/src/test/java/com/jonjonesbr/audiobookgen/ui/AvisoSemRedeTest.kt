package com.jonjonesbr.audiobookgen.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvisoSemRedeTest {

    private val textoSemConexao = "Sem conexão. Verifique a internet."

    private fun decide(erro: String?, motorExigeRede: Boolean, online: Boolean): Boolean =
        deveAbrirAvisoSemRede(erro, motorExigeRede, online, textoSemConexao)

    @Test
    fun semErroNaoAbreAviso() {
        assertFalse(decide(null, motorExigeRede = true, online = false))
    }

    @Test
    fun motorSemRedeNaoAbreAviso() {
        assertFalse(decide("Falha qualquer", motorExigeRede = false, online = false))
    }

    @Test
    fun online_comErroQueNaoEDeRedeNaoAbreAviso() {
        assertFalse(decide("Falha qualquer", motorExigeRede = true, online = true))
    }

    @Test
    fun offline_comMotorDeRedeAbreAviso() {
        assertTrue(decide("Falha qualquer", motorExigeRede = true, online = false))
    }

    @Test
    fun online_comMensagemDeSemConexaoAbreAviso() {
        assertTrue(decide(textoSemConexao, motorExigeRede = true, online = true))
    }
}
