package com.jonjonesbr.audiobookgen.apoio

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Servidor HTTP/1.1 mínimo em 127.0.0.1, numa porta livre, para os testes que precisam de "rede" sem sair da
 * máquina do CI. Cada rota responde com uma função que recebe a requisição gravada e devolve a resposta.
 *
 * Usado no lugar de mocks do HttpURLConnection porque o código do app abre a conexão sozinho: assim o teste passa
 * pelo mesmo caminho (cabeçalhos, Range, códigos de erro) que o app usa com o servidor real. Feito sobre
 * ServerSocket porque o com.sun.net.httpserver do JDK não existe no classpath dos testes Android.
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

    private val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val rotas = ConcurrentHashMap<String, (Requisicao) -> Resposta>()
    private val contagem = ConcurrentHashMap<String, AtomicInteger>()

    /** Todas as requisições recebidas, na ordem de chegada. */
    val requisicoes = CopyOnWriteArrayList<Requisicao>()

    init {
        thread(isDaemon = true, name = "servidor-http-teste") {
            while (!socket.isClosed) {
                val conexao = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                }
                thread(isDaemon = true) { atender(conexao) }
            }
        }
    }

    val base: String get() = "http://127.0.0.1:${socket.localPort}"

    fun rota(caminho: String, resposta: (Requisicao) -> Resposta) {
        rotas[caminho] = resposta
    }

    /** Serve [conteudo] como um arquivo estático que aceita `Range: bytes=N-` e `bytes=N-M` (206 + Content-Range). */
    fun arquivo(caminho: String, conteudo: ByteArray) =
        rota(caminho) { req -> fatiar(conteudo, req.cabecalhos["range"]) }

    fun vezes(caminho: String): Int = contagem[caminho]?.get() ?: 0

    private fun atender(conexao: Socket) {
        conexao.use {
            try {
                val entrada = BufferedInputStream(conexao.getInputStream())
                val req = lerRequisicao(entrada) ?: return
                requisicoes += req
                contagem.getOrPut(req.caminho) { AtomicInteger() }.incrementAndGet()
                val resposta = rotas[req.caminho]?.invoke(req) ?: Resposta(NAO_ENCONTRADO)
                escrever(conexao, resposta)
            } catch (_: IOException) {
                // O cliente desistiu no meio (ex.: cancelamento): nada a responder.
            }
        }
    }

    private fun lerRequisicao(entrada: InputStream): Requisicao? {
        val primeira = lerLinha(entrada)?.takeIf { it.isNotBlank() } ?: return null
        val partes = primeira.split(' ')
        val cabecalhos = generateSequence { lerLinha(entrada)?.takeIf { it.isNotEmpty() } }
            .filter { ':' in it }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val tamanho = cabecalhos["content-length"]?.toIntOrNull() ?: 0
        val corpo = ByteArray(tamanho)
        var lidos = 0
        while (lidos < tamanho) {
            val n = entrada.read(corpo, lidos, tamanho - lidos)
            if (n < 0) break
            lidos += n
        }
        val caminho = partes.getOrElse(1) { "/" }.substringBefore('?')
        return Requisicao(partes[0], caminho, cabecalhos, String(corpo, 0, lidos, Charsets.UTF_8))
    }

    private fun lerLinha(entrada: InputStream): String? {
        val linha = ByteArrayOutputStream()
        while (true) {
            val b = entrada.read()
            if (b < 0) return if (linha.size() == 0) null else linha.toString("UTF-8")
            if (b == '\n'.code) return linha.toString("UTF-8").trimEnd('\r')
            linha.write(b)
        }
    }

    private fun escrever(conexao: Socket, resposta: Resposta) {
        val cabecalho = StringBuilder("HTTP/1.1 ${resposta.codigo} X\r\n")
        resposta.cabecalhos.forEach { (k, v) -> cabecalho.append("$k: $v\r\n") }
        cabecalho.append("Content-Length: ${resposta.corpo.size}\r\n")
        cabecalho.append("Connection: close\r\n\r\n")
        val saida = conexao.getOutputStream()
        saida.write(cabecalho.toString().toByteArray(Charsets.ISO_8859_1))
        saida.write(resposta.corpo)
        saida.flush()
    }

    override fun close() = socket.close()

    companion object {
        const val NAO_ENCONTRADO = 404
        private const val BACKLOG = 50

        fun fatiar(conteudo: ByteArray, range: String?): Resposta {
            val pedido = range?.removePrefix("bytes=")?.split('-') ?: return Resposta(200, conteudo)
            val inicio = pedido[0].toInt()
            val fim = pedido.getOrNull(1)?.takeIf { it.isNotBlank() }?.toInt() ?: (conteudo.size - 1)
            return if (inicio >= conteudo.size) {
                Resposta(416, cabecalhos = mapOf("Content-Range" to "bytes */${conteudo.size}"))
            } else {
                val faixa = conteudo.copyOfRange(inicio, fim + 1)
                Resposta(206, faixa, mapOf("Content-Range" to "bytes $inicio-$fim/${conteudo.size}"))
            }
        }
    }
}
