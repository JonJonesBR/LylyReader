package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class CorpoDeErroHttpTest {
    /** Fluxo que anota se foi fechado, para provar que a leitura fecha o corpo do erro. */
    private class FluxoMarcado(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var fechado = false
        override fun close() {
            fechado = true
            super.close()
        }
    }

    @Test
    fun corpoMaiorQueOLimiteFicaCortadoNoLimite() {
        val corpo = "a".repeat(LIMITE_CORPO_ERRO_BYTES * 3)
        val lido = lerCorpoDeErroHttp(ByteArrayInputStream(corpo.toByteArray()))
        assertEquals(LIMITE_CORPO_ERRO_BYTES, lido.length)
        assertEquals(corpo.take(LIMITE_CORPO_ERRO_BYTES), lido)
    }

    @Test
    fun corpoMenorQueOLimiteEntraInteiro() {
        val lido = lerCorpoDeErroHttp(ByteArrayInputStream("quota excedida".toByteArray()))
        assertEquals("quota excedida", lido)
    }

    @Test
    fun corpoVazioDevolveVazio() {
        assertEquals("", lerCorpoDeErroHttp(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun fluxoNuloDevolveVazio() {
        assertEquals("", lerCorpoDeErroHttp(null))
    }

    @Test
    fun respeitaLimiteInformado() {
        assertEquals("abc", lerCorpoDeErroHttp(ByteArrayInputStream("abcdef".toByteArray()), limite = 3))
    }

    @Test
    fun chaveRepetidaPeloServidorViraAsteriscos() {
        val corpo = "token minha-chave-livre recusado; Bearer abcdefgh12345678"
        val lido = lerCorpoDeErroHttp(ByteArrayInputStream(corpo.toByteArray()), chave = "minha-chave-livre")
        assertEquals("token *** recusado; Bearer ***", lido)
    }

    @Test
    fun chaveVaziaOuCurtaNaoMexeNaMensagem() {
        val corpo = "modelo a não existe"
        assertEquals(corpo, lerCorpoDeErroHttp(ByteArrayInputStream(corpo.toByteArray()), chave = ""))
        assertEquals(corpo, lerCorpoDeErroHttp(ByteArrayInputStream(corpo.toByteArray()), chave = "a"))
    }

    @Test
    fun fechaOFluxoAoLer() {
        val fluxo = FluxoMarcado("erro".toByteArray())
        lerCorpoDeErroHttp(fluxo)
        assertTrue(fluxo.fechado)
    }

    @Test
    fun fechaOFluxoMesmoComCorpoMaior() {
        val fluxo: InputStream = FluxoMarcado("x".repeat(LIMITE_CORPO_ERRO_BYTES * 2).toByteArray())
        lerCorpoDeErroHttp(fluxo)
        assertTrue((fluxo as FluxoMarcado).fechado)
    }

    @Test
    fun preservaAcentosDentroDoLimite() {
        assertEquals("não autorizado", lerCorpoDeErroHttp(ByteArrayInputStream("não autorizado".toByteArray())))
    }
}
