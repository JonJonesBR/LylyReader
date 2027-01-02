package com.jonjonesbr.audiobookgen.tts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class ConcorrenciaNuvemTtsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `AzureSpeechTtsEngine isola sucessos e erros em chamadas concorrentes`() = runBlocking {
        comServidorHttpConcorrente { porta ->
            val engine = AzureSpeechTtsEngine()
            val config = AzureSpeechConfig(apiKey = "chave-teste", region = "brazilsouth")
            val endpoint = "http://127.0.0.1:$porta/cognitiveservices/v1"
            val casos = casosMisto()

            val resultados = casos.mapIndexed { idx, caso ->
                async(Dispatchers.IO) {
                    val saida = File(temp.root, "azure-$idx.mp3")
                    val res = engine.synthesizeComEndpoint(
                        texto = caso.texto,
                        voiceId = "azure-pt-BR-FranciscaNeural",
                        config = config,
                        ritmo = RITMO_PADRAO,
                        outFile = saida,
                        endpointOverride = endpoint,
                    )
                    caso to (res to saida)
                }
            }.awaitAll()

            validarResultados(resultados)
        }
    }

    @Test
    fun `OpenAiCompatibleTtsEngine isola sucessos e erros em chamadas concorrentes`() = runBlocking {
        comServidorHttpConcorrente { porta ->
            val engine = OpenAiCompatibleTtsEngine()
            val config = OpenAiTtsConfig(baseUrl = "http://127.0.0.1:$porta", apiKey = "sk-teste")
            val casos = casosMisto()

            val resultados = casos.mapIndexed { idx, caso ->
                async(Dispatchers.IO) {
                    val saida = File(temp.root, "openai-$idx.mp3")
                    val res = engine.synthesizeSync(caso.texto, "openai-alloy", config, RITMO_PADRAO, saida)
                    caso to (res to saida)
                }
            }.awaitAll()

            validarResultados(resultados)
        }
    }

    @Test
    fun `sintetizarComErro preserva motivo individual sob concorrencia`() = runBlocking {
        val sintetizador = object : TtsSynthesizer {
            override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? = null
            override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
                delay(ATRASO_SINTESE_MS)
                return when {
                    texto.startsWith("OK:") -> ResultadoSintese.Sucesso("/tmp/$texto.mp3")
                    else -> ResultadoSintese.Falha("erro-$texto")
                }
            }
        }
        val entradas = listOf("OK:a", "429-a", "OK:b", "500-b", "OK:c", "401-c")
        val resultados = entradas.map { entrada ->
            async(Dispatchers.IO) { entrada to sintetizador.sintetizarComErro(entrada, "voz", RITMO_PADRAO) }
        }.awaitAll()

        for ((entrada, resultado) in resultados) {
            if (entrada.startsWith("OK:")) {
                assertEquals(ResultadoSintese.Sucesso("/tmp/$entrada.mp3"), resultado)
            } else {
                assertEquals(ResultadoSintese.Falha("erro-$entrada"), resultado)
            }
        }
    }

    private fun casosMisto(): List<CasoConcorrencia> = listOf(
        CasoConcorrencia("OK_A", byteMarcador = MARCADOR_A, erroEsperado = null),
        CasoConcorrencia("FALHA_429", byteMarcador = 0, erroEsperado = "429"),
        CasoConcorrencia("OK_B", byteMarcador = MARCADOR_B, erroEsperado = null),
        CasoConcorrencia("FALHA_500", byteMarcador = 0, erroEsperado = "500"),
        CasoConcorrencia("OK_C", byteMarcador = MARCADOR_C, erroEsperado = null),
        CasoConcorrencia("FALHA_429", byteMarcador = 0, erroEsperado = "429"),
        CasoConcorrencia("OK_D", byteMarcador = MARCADOR_D, erroEsperado = null),
        CasoConcorrencia("FALHA_500", byteMarcador = 0, erroEsperado = "500"),
    )

    private fun validarResultados(resultados: List<Pair<CasoConcorrencia, Pair<Result<Unit>, File>>>) {
        for ((caso, par) in resultados) {
            val (res, arquivo) = par
            if (caso.erroEsperado == null) {
                assertTrue("Esperava sucesso para ${caso.texto}: ${res.exceptionOrNull()}", res.isSuccess)
                val esperado = ByteArray(TAMANHO_AUDIO_OK) { caso.byteMarcador }
                assertArrayEquals(esperado, arquivo.readBytes())
            } else {
                assertTrue("Esperava falha para ${caso.texto}", res.isFailure)
                val msg = res.exceptionOrNull()?.message.orEmpty()
                assertTrue("Esperava ${caso.erroEsperado} em '$msg'", msg.contains(caso.erroEsperado))
            }
        }
    }

    private suspend fun comServidorHttpConcorrente(bloco: suspend (Int) -> Unit) {
        val servidor = ServerSocket(0, BACKLOG_SERVIDOR, InetAddress.getByName("127.0.0.1"))
        val clientes = CopyOnWriteArrayList<Thread>()
        val aceitador = thread(isDaemon = true) {
            while (!servidor.isClosed) {
                val sock = runCatching { servidor.accept() }.getOrNull() ?: break
                clientes += thread(isDaemon = true) {
                    sock.use { cliente ->
                        val corpo = lerCorpoRequisicao(cliente.getInputStream())
                        val resposta = montarResposta(corpo)
                        cliente.getOutputStream().apply {
                            write(resposta)
                            flush()
                        }
                    }
                }
            }
        }
        try {
            bloco(servidor.localPort)
        } finally {
            runCatching { servidor.close() }
            aceitador.join(JOIN_TIMEOUT_MS)
            clientes.forEach { it.join(JOIN_TIMEOUT_MS) }
        }
    }

    private fun lerCorpoRequisicao(input: InputStream): String {
        val cabecalhos = ByteArrayOutputStream()
        var terminou = false
        while (!terminou) {
            val b = input.read()
            if (b == -1) break
            cabecalhos.write(b)
            val atual = cabecalhos.toByteArray()
            if (atual.size >= FIM_CABECALHO.size) {
                terminou = atual.copyOfRange(atual.size - FIM_CABECALHO.size, atual.size)
                    .contentEquals(FIM_CABECALHO)
            }
        }
        val textoCabecalhos = cabecalhos.toString(Charsets.ISO_8859_1.name())
        val len = textoCabecalhos.lineSequence()
            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
        val bytesCorpo = ByteArray(len)
        var lidos = 0
        while (lidos < len) {
            val n = input.read(bytesCorpo, lidos, len - lidos)
            if (n <= 0) break
            lidos += n
        }
        return String(bytesCorpo, 0, lidos, Charsets.UTF_8)
    }

    private fun montarResposta(corpo: String): ByteArray {
        val (status, bytes) = when {
            corpo.contains("FALHA_429") -> "429 Too Many Requests" to "rate limit".toByteArray(Charsets.UTF_8)
            corpo.contains("FALHA_500") -> "500 Internal Server Error" to "server error".toByteArray(Charsets.UTF_8)
            else -> {
                val marcador: Byte = when {
                    corpo.contains("OK_A") -> MARCADOR_A
                    corpo.contains("OK_B") -> MARCADOR_B
                    corpo.contains("OK_C") -> MARCADOR_C
                    else -> MARCADOR_D
                }
                "200 OK" to ByteArray(TAMANHO_AUDIO_OK) { marcador }
            }
        }
        val cabecalho = "HTTP/1.1 $status\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            .toByteArray(Charsets.US_ASCII)
        return cabecalho + bytes
    }

    private data class CasoConcorrencia(
        val texto: String,
        val byteMarcador: Byte,
        val erroEsperado: String?,
    )

    private companion object {
        const val RITMO_PADRAO = 100
        const val TAMANHO_AUDIO_OK = 1_024
        const val BACKLOG_SERVIDOR = 16
        const val JOIN_TIMEOUT_MS = 2_000L
        const val ATRASO_SINTESE_MS = 10L
        const val MARCADOR_A: Byte = 0x11
        const val MARCADOR_B: Byte = 0x22
        const val MARCADOR_C: Byte = 0x33
        const val MARCADOR_D: Byte = 0x44
        val FIM_CABECALHO = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
    }
}
