package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviaDoInicioTest {

    private val pedido = PedidoDePreviaDoInicio("livro.txt", "voz", "onnx", 100, "padrao")
    private val pedidos = mutableListOf<PedidoDePreviaDoInicio>()
    private val respostas = mutableListOf<CompletableDeferred<ResultadoAmostra>>()
    private val tocados = mutableListOf<String>()
    private val tocando = MutableStateFlow(false)
    private var impedimento: String? = null
    private var aceitaEnvio = true
    private var mensagem: String? = null

    private val previa = PreviaDoInicio(
        CoroutineScope(Dispatchers.Unconfined),
        PortasDaPrevia(
            impedimento = { impedimento },
            confirmarEnvio = { aceitaEnvio },
            gerar = {
                pedidos += it
                CompletableDeferred<ResultadoAmostra>().also(respostas::add).await()
            },
            tocar = {
                tocados += it
                tocando.value = true
            },
            parar = { tocando.value = false },
            tocando = tocando,
            tocandoAgora = { tocando.value },
            mensagemDeFalha = "falhou"
        )
    ) { _, texto -> mensagem = texto }

    @Test
    fun `toca a resposta e volta a parada quando o audio acaba`() {
        previa.alternar(pedido)
        assertEquals(EstadoDaPrevia.PREPARANDO, previa.estado)
        respostas.single().complete(ResultadoAmostra.Pronta("a.wav"))
        assertEquals(EstadoDaPrevia.TOCANDO, previa.estado)
        tocando.value = false
        assertEquals(EstadoDaPrevia.PARADA, previa.estado)
    }

    @Test
    fun `resposta de pedido invalidado ou cancelado e descartada`() {
        previa.alternar(pedido.copy(ritmo = 120))
        previa.invalidar()
        previa.alternar(pedido.copy(ritmo = 120, voz = "outra"))
        previa.alternar(pedido)
        respostas.forEach { it.complete(ResultadoAmostra.Pronta("velha.wav")) }
        assertEquals(emptyList<String>(), tocados)
        assertEquals(EstadoDaPrevia.PARADA, previa.estado)
        previa.alternar(pedido.copy(ritmo = 120, voz = "outra"))
        respostas.last().complete(ResultadoAmostra.Pronta("nova.wav"))
        assertEquals(listOf("nova.wav"), tocados)
        assertEquals("outra", pedidos.last().voz)
    }

    @Test
    fun `invalidar durante a reproducao para o audio`() {
        previa.alternar(pedido)
        respostas.single().complete(ResultadoAmostra.Pronta("a.wav"))
        previa.invalidar()
        assertEquals(false, tocando.value)
        assertEquals(EstadoDaPrevia.DISPONIVEL, previa.estado)
    }

    @Test
    fun `usa rede nos motores online e na voz android que precisa de internet ou e desconhecida`() {
        fun voz(id: String, internet: Boolean) =
            VoiceOption(id, id, "pt-BR", false, "android", precisaInternet = internet)
        val vozes = listOf(voz("local", false), voz("nuvem", true))
        assertEquals(true, previaUsaRede("edge", "x", vozes))
        assertEquals(false, previaUsaRede("onnx", "x", vozes))
        assertEquals(false, previaUsaRede("android", "local", vozes))
        assertEquals(true, previaUsaRede("android", "nuvem", vozes))
        assertEquals(true, previaUsaRede("android", "sumida", vozes))
        val generica = listOf(voz("motor", false).copy(isGenerico = true))
        assertEquals(true, previaUsaRede("android", "motor", generica))
        assertEquals(false, previaExigeRede("android", "motor", generica))
        assertEquals(false, previaExigeRede("android", "sumida", vozes))
        assertEquals(true, previaExigeRede("android", "nuvem", vozes))
    }

    @Test
    fun `envio cancelado nao gera nada`() {
        aceitaEnvio = false
        previa.alternar(pedido)
        assertEquals(emptyList<PedidoDePreviaDoInicio>(), pedidos)
        assertEquals(EstadoDaPrevia.DISPONIVEL, previa.estado)
    }

    @Test
    fun `erro e recuperavel no clique seguinte`() {
        impedimento = "sem chave"
        previa.alternar(pedido)
        assertEquals(EstadoDaPrevia.ERRO, previa.estado)
        assertEquals("sem chave", mensagem)
        impedimento = null
        previa.alternar(pedido)
        assertEquals(EstadoDaPrevia.PREPARANDO, previa.estado)
        respostas.single().complete(ResultadoAmostra.Falha("motor"))
        assertEquals(EstadoDaPrevia.ERRO, previa.estado)
        assertEquals("motor", mensagem)
    }
}
