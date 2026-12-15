package com.jonjonesbr.audiobookgen.apoio

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Servidor HTTP de verdade em 127.0.0.1, numa porta livre, para os testes que precisam de "rede" sem sair
 * da máquina do CI. Cada rota responde com uma função que recebe a requisição gravada e devolve a resposta.
 *
 * Usado no lugar de mocks do HttpURLConnection porque o código do app abre a conexão sozinho: assim o teste
 * passa pelo mesmo caminho (cabeçalhos, Range, códigos de erro) que o app usa com o servidor real.
 */
class ServidorHttpLocal : AutoCloseable {

    data class Requisicao(
        val metodo: String,
        val caminho: String,
        val cabecalhos: Map<String, String>,
        val corpo: String,
    )

    class Resposta(
        val codigo: Int,
        val corpo: ByteArray = ByteArray(0),
        val cabecalhos: Map<String, String> = emptyMap(),
    )

    private val servidor: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val rotas = ConcurrentHashMap<String, (Requisicao) -> Resposta>()
    private val contagem = ConcurrentHashMap<String, AtomicInteger>()

    /** Todas as requisições recebidas, na ordem de chegada. */
    val requisicoes = CopyOnWriteArrayList<Requisicao>()

    init {
        servidor.createContext("/") { troca -> atender(troca) }
        servidor.start()
    }

    val base: String get() = "http://127.0.0.1:${servidor.address.port}"

    fun rota(caminho: String, resposta: (Requisicao) -> Resposta) {
        rotas[caminho] = resposta
    }

    /** Serve [conteudo] como um arquivo estático que aceita `Range: bytes=N-` e `bytes=N-M` (206 + Content-Range). */
    fun arquivo(caminho: String, conteudo: ByteArray) =
        rota(caminho) { req -> fatiar(conteudo, req.cabecalhos["range"]) }

    fun vezes(caminho: String): Int = contagem[caminho]?.get() ?: 0

    private fun atender(troca: HttpExchange) {
        try {
            val caminho = troca.requestURI.path
            val cabecalhos = troca.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
            val corpo = troca.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = Requisicao(troca.requestMethod, caminho, cabecalhos, corpo)
            requisicoes += req
            contagem.getOrPut(caminho) { AtomicInteger() }.incrementAndGet()
            val resposta = rotas[caminho]?.invoke(req) ?: Resposta(NAO_ENCONTRADO)
            resposta.cabecalhos.forEach { (k, v) -> troca.responseHeaders.add(k, v) }
            val tamanho = if (resposta.corpo.isEmpty()) -1L else resposta.corpo.size.toLong()
            troca.sendResponseHeaders(resposta.codigo, tamanho)
            if (resposta.corpo.isNotEmpty()) troca.responseBody.write(resposta.corpo)
        } finally {
            troca.close()
        }
    }

    override fun close() = servidor.stop(0)

    companion object {
        const val NAO_ENCONTRADO = 404

        fun fatiar(conteudo: ByteArray, range: String?): Resposta {
            val pedido = range?.removePrefix("bytes=")?.split('-') ?: return Resposta(200, conteudo)
            val inicio = pedido[0].toInt()
            val fim = pedido.getOrNull(1)?.takeIf { it.isNotBlank() }?.toInt() ?: (conteudo.size - 1)
            if (inicio >= conteudo.size) {
                return Resposta(416, cabecalhos = mapOf("Content-Range" to "bytes */${conteudo.size}"))
            }
            val faixa = conteudo.copyOfRange(inicio, fim + 1)
            return Resposta(206, faixa, mapOf("Content-Range" to "bytes $inicio-$fim/${conteudo.size}"))
        }
    }
}
