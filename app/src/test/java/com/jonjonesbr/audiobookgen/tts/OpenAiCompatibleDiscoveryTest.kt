package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class OpenAiCompatibleDiscoveryTest {

    private fun comServidorLocal(
        responder: (caminho: String, auth: String?) -> Pair<Int, String>,
        bloco: (porta: Int) -> Unit
    ) {
        val servidor = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!servidor.isClosed) {
                val cliente = runCatching { servidor.accept() }.getOrNull() ?: break
                cliente.use { sock ->
                    val leitor = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val linha = leitor.readLine().orEmpty()
                    val caminho = linha.split(" ").getOrElse(1) { "/" }
                    val auth = generateSequence { leitor.readLine() }
                        .takeWhile { it.isNotEmpty() }
                        .firstOrNull { it.startsWith("Authorization:", ignoreCase = true) }
                        ?.substringAfter(":")
                        ?.trim()
                    val (codigo, corpo) = responder(caminho, auth)
                    val bytes = corpo.toByteArray(Charsets.UTF_8)
                    val cabecalho = "HTTP/1.1 $codigo OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    sock.getOutputStream().apply {
                        write(cabecalho.toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }
        try {
            bloco(servidor.localPort)
        } finally {
            runCatching { servidor.close() }
            worker.join(1_000L)
        }
    }

    @Test
    fun `urlBaseApi e endpointsDescoberta normalizam raiz, v1 e endpoint completo`() {
        assertEquals(
            "http://192.168.1.10:8880/v1",
            OpenAiCompatibleDiscovery.urlBaseApi("http://192.168.1.10:8880")
        )
        assertEquals(
            "https://api.openai.com/v1",
            OpenAiCompatibleDiscovery.urlBaseApi("https://api.openai.com/v1/audio/speech")
        )
        assertEquals(
            "https://proxy.example.com/tts/v1/audio/voices" to "https://proxy.example.com/tts/v1/models",
            OpenAiCompatibleDiscovery.endpointsDescoberta("https://proxy.example.com/tts/v1/")
        )
    }

    @Test
    fun `extrairVozesDeJson suporta lista de strings, objetos e array raiz`() {
        val kokoro = """{"voices": ["pf_dora", "pm_alex", "pf_dora", " "]}"""
        assertEquals(listOf("pf_dora", "pm_alex"), OpenAiCompatibleDiscovery.extrairVozesDeJson(kokoro))

        val objetos = """{"voices": [{"id": "alloy"}, {"voice_id": "coral"}, {"name": "nova"}]}"""
        assertEquals(listOf("alloy", "coral", "nova"), OpenAiCompatibleDiscovery.extrairVozesDeJson(objetos))

        val arrayRaiz = """["voz_a", "voz_b"]"""
        assertEquals(listOf("voz_a", "voz_b"), OpenAiCompatibleDiscovery.extrairVozesDeJson(arrayRaiz))

        assertTrue(OpenAiCompatibleDiscovery.extrairVozesDeJson("nao e json").isEmpty())
    }

    @Test
    fun `extrairModelosDeJson e sugerirModelo priorizam modelos de TTS`() {
        val json = """{"data": [{"id": "gpt-4o"}, {"id": "kokoro-v1"}, {"id": "whisper-1"}]}"""
        val modelos = OpenAiCompatibleDiscovery.extrairModelosDeJson(json)
        assertEquals(listOf("gpt-4o", "kokoro-v1", "whisper-1"), modelos)
        assertEquals("kokoro-v1", OpenAiCompatibleDiscovery.sugerirModelo(modelos))
        assertEquals("outro-modelo", OpenAiCompatibleDiscovery.sugerirModelo(listOf("outro-modelo")))
        assertNull(OpenAiCompatibleDiscovery.sugerirModelo(emptyList()))
    }

    @Test
    fun `mesclarVozesDescobertas preserva existentes sem duplicar`() {
        val mescladas = OpenAiCompatibleDiscovery.mesclarVozesDescobertas(
            "pf_dora, minha_voz",
            listOf("pm_alex", "pf_dora", "af_heart")
        )
        assertEquals("pf_dora, minha_voz, pm_alex, af_heart", mescladas)
    }

    @Test
    fun `testarConexaoSync puxa vozes e modelos de servidor local`() {
        comServidorLocal({ caminho, _ ->
            when (caminho) {
                "/v1/audio/voices" -> 200 to """{"voices": ["pf_dora", "pm_alex"]}"""
                "/v1/models" -> 200 to """{"data": [{"id": "kokoro"}]}"""
                else -> 404 to ""
            }
        }) { porta ->
            val base = "http://127.0.0.1:$porta"
            val res = OpenAiCompatibleDiscovery.testarConexaoSync(base, "").getOrThrow()
            assertEquals(listOf("pf_dora", "pm_alex"), res.vozes)
            assertEquals(listOf("kokoro"), res.modelos)
        }
    }

    @Test
    fun `testarConexaoSync aceita servidor sem endpoint de vozes e reprova 401`() {
        comServidorLocal({ caminho, auth ->
            when {
                caminho == "/v1/audio/voices" -> 404 to ""
                caminho == "/v1/models" && auth == "Bearer ok" ->
                    200 to """{"data": [{"id": "gpt-4o-mini-tts"}]}"""
                caminho == "/v1/models" -> 401 to ""
                else -> 404 to ""
            }
        }) { porta ->
            val base = "http://127.0.0.1:$porta/v1"
            val ok = OpenAiCompatibleDiscovery.testarConexaoSync(base, "ok").getOrThrow()
            assertTrue(ok.vozes.isEmpty())
            assertEquals(listOf("gpt-4o-mini-tts"), ok.modelos)

            val recusado = OpenAiCompatibleDiscovery.testarConexaoSync(base, "errada")
            assertTrue(recusado.isFailure)
            assertTrue(recusado.exceptionOrNull()?.message.orEmpty().contains("401"))
        }
    }

    @Test
    fun `testarConexaoSync nao segue redirecionamento HTTP`() {
        var destinoAlcancado = false
        val servidor = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!servidor.isClosed) {
                val cliente = runCatching { servidor.accept() }.getOrNull() ?: break
                cliente.use { sock ->
                    val leitor = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val linha = leitor.readLine().orEmpty()
                    val caminho = linha.split(" ").getOrElse(1) { "/" }
                    generateSequence { leitor.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    val resposta = if (caminho == "/alvo") {
                        destinoAlcancado = true
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
                    } else {
                        "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${servidor.localPort}/alvo\r\n" +
                            "Content-Length: 0\r\nConnection: close\r\n\r\n"
                    }
                    sock.getOutputStream().apply {
                        write(resposta.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }
        }
        try {
            val res = OpenAiCompatibleDiscovery.testarConexaoSync("http://127.0.0.1:${servidor.localPort}", "segredo")
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("302"))
            assertTrue(!destinoAlcancado)
        } finally {
            runCatching { servidor.close() }
            worker.join(1_000L)
        }
    }
}
