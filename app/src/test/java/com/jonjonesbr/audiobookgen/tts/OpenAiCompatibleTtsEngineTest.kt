package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class OpenAiCompatibleTtsEngineTest {

    @get:Rule val pasta = TemporaryFolder()

    @After
    fun limparEstadoCompartilhado() {
        VoiceCatalog.atualizarVozesOpenAi("")
        limparInstrucoesOpenAiRecusadas()
    }

    @Test
    fun `endpointFromBase normaliza raiz, v1 e endpoint completo`() {
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OpenAiCompatibleTtsEngine.endpointFromBase("https://api.openai.com")
        )
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OpenAiCompatibleTtsEngine.endpointFromBase("https://api.openai.com/v1/")
        )
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OpenAiCompatibleTtsEngine.endpointFromBase("https://api.openai.com/v1/audio/speech")
        )
        assertEquals(
            "http://192.168.1.50:8880/v1/audio/speech",
            OpenAiCompatibleTtsEngine.endpointFromBase("http://192.168.1.50:8880")
        )
        assertEquals(
            "https://proxy.example.com/tts/v1/audio/speech",
            OpenAiCompatibleTtsEngine.endpointFromBase("https://proxy.example.com/tts/v1")
        )
    }

    @Test
    fun `validarEndpoint aceita https publico e http apenas em rede local`() {
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("https://api.openai.com/v1").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://localhost:8880").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://127.0.0.1:8880/v1").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://192.168.0.15:8880").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://10.0.0.5:8000").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://172.16.0.2:8000").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://100.64.1.2:8000").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://servidor.local:8880").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://[::1]:8880").isSuccess)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://[fd12:3456::1]:8880").isSuccess)

        val httpPublico = OpenAiCompatibleTtsEngine.validarEndpoint("http://example.com/v1")
        assertTrue(httpPublico.isFailure)
        assertTrue(httpPublico.exceptionOrNull()?.message.orEmpty().contains("http apenas rede local"))

        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://fdroid.org/v1").isFailure)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("http://172.32.0.1:8880").isFailure)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("").isFailure)
        assertTrue(OpenAiCompatibleTtsEngine.validarEndpoint("ftp://192.168.1.2").isFailure)
    }

    @Test
    fun `velocidade respeita limites da especificacao OpenAI`() {
        assertEquals(1.0f, OpenAiCompatibleTtsEngine.velocidade(100), 1e-4f)
        assertEquals(0.25f, OpenAiCompatibleTtsEngine.velocidade(10), 1e-4f)
        assertEquals(4.0f, OpenAiCompatibleTtsEngine.velocidade(500), 1e-4f)
    }

    @Test
    fun `parseVozesPersonalizadas separa por virgula, ponto e virgula ou quebra de linha`() {
        val vozes = OpenAiCompatibleTtsEngine.parseVozesPersonalizadas(" pf_dora, pm_alex;\nalloy\npf_dora ")
        assertEquals(listOf("pf_dora", "pm_alex", "alloy"), vozes)
    }

    @Test
    fun `montarCorpoJson inclui instrucoes apenas quando informadas`() {
        val comInst = OpenAiCompatibleTtsEngine.montarCorpoJson(
            texto = "Ola",
            voz = "coral",
            modelo = "",
            ritmo = 120,
            instrucoes = "Tom calmo de suspense"
        )
        assertEquals(OpenAiCompatibleTtsEngine.DEFAULT_MODEL, comInst.getString("model"))
        assertEquals("coral", comInst.getString("voice"))
        assertEquals("mp3", comInst.getString("response_format"))
        assertEquals(1.2, comInst.getDouble("speed"), 1e-3)
        assertEquals("Tom calmo de suspense", comInst.getString("instructions"))

        val semInst = OpenAiCompatibleTtsEngine.montarCorpoJson(
            texto = "Ola",
            voz = "alloy",
            modelo = "tts-1",
            ritmo = 100,
            instrucoes = "   "
        )
        assertEquals("tts-1", semInst.getString("model"))
        assertFalse(semInst.has("instructions"))
    }

    @Test
    fun `deveRepetirSemInstrucoes apenas para 400 ou 422 com instrucoes`() {
        assertTrue(OpenAiCompatibleTtsEngine.deveRepetirSemInstrucoes(400, true))
        assertTrue(OpenAiCompatibleTtsEngine.deveRepetirSemInstrucoes(422, true))
        assertFalse(OpenAiCompatibleTtsEngine.deveRepetirSemInstrucoes(400, false))
        assertFalse(OpenAiCompatibleTtsEngine.deveRepetirSemInstrucoes(401, true))
        assertFalse(OpenAiCompatibleTtsEngine.deveRepetirSemInstrucoes(500, true))
    }

    @Test
    fun `revisao de cache muda ao trocar url, modelo ou instrucoes`() {
        val base = TtsChunkCache.revisaoComOpcoesOpenAi(
            revisaoAtual = "x",
            voiceId = "openai-alloy",
            baseUrl = "https://api.openai.com/v1",
            modelo = "gpt-4o-mini-tts",
            instrucoes = ""
        )
        val outroModelo = TtsChunkCache.revisaoComOpcoesOpenAi(
            revisaoAtual = "x",
            voiceId = "openai-alloy",
            baseUrl = "https://api.openai.com/v1",
            modelo = "tts-1",
            instrucoes = ""
        )
        val comInstrucoes = TtsChunkCache.revisaoComOpcoesOpenAi(
            revisaoAtual = "x",
            voiceId = "openai-alloy",
            baseUrl = "https://api.openai.com/v1",
            modelo = "gpt-4o-mini-tts",
            instrucoes = "Voz dramatica"
        )
        assertNotEquals(base, outroModelo)
        assertNotEquals(base, comInstrucoes)
        assertEquals(
            "x",
            TtsChunkCache.revisaoComOpcoesOpenAi("x", "pocket-ptbr-rafael", "https://api.openai.com/v1", "tts-1", "")
        )
    }

    @Test
    fun `catalogo de vozes OpenAI usa personalizadas quando preenchidas e restaura padroes`() {
        val padroes = VoiceCatalog.forEngine("openai")
        assertTrue(padroes.any { it.id == "openai-alloy" })

        VoiceCatalog.atualizarVozesOpenAi("pf_dora, pm_alex")
        val personalizadas = VoiceCatalog.forEngine("openai")
        assertEquals(listOf("openai-pf_dora", "openai-pm_alex"), personalizadas.map { it.id })
        assertEquals("openai", VoiceCatalog.effectiveEngine("openai-pf_dora", "edge"))

        VoiceCatalog.atualizarVozesOpenAi("")
        assertEquals(padroes.size, VoiceCatalog.forEngine("openai").size)
    }

    @Test
    fun `TtsErrorMapper traduz erros especificos da API OpenAI`() {
        assertEquals(
            R.string.erro_tts_openai_recusada,
            TtsErrorMapper.toUserMessageRes("openai http 401: invalid key")
        )
        assertEquals(
            R.string.erro_tts_openai_http_publico,
            TtsErrorMapper.toUserMessageRes("openai http apenas rede local")
        )
        assertEquals(
            R.string.erro_tts_openai_url_invalida,
            TtsErrorMapper.toUserMessageRes("openai url invalida")
        )
    }

    @Test
    fun `memoriza combinacao endpoint e modelo que recusou instructions`() {
        val endpoint = "http://localhost:8880/v1/audio/speech"
        val modelo = "kokoro"
        assertFalse(instrucoesOpenAiJaRecusadas(endpoint, modelo))

        registrarInstrucoesOpenAiRecusadas(endpoint, modelo)

        assertTrue(instrucoesOpenAiJaRecusadas(endpoint, modelo))
        assertFalse(instrucoesOpenAiJaRecusadas(endpoint, "outro-modelo"))
    }

    @Test
    fun `synthesizeSync nao segue redirecionamento HTTP`() {
        var destinoAlcancado = false
        val servidor = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!servidor.isClosed) {
                val cliente = runCatching { servidor.accept() }.getOrNull() ?: break
                cliente.use { sock ->
                    val leitor = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val linha = leitor.readLine().orEmpty()
                    val caminho = linha.split(" ").getOrElse(1) { "/" }
                    val cabecalhos = generateSequence { leitor.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    val len = cabecalhos.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                        ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                    if (len > 0) repeat(len) { leitor.read() }
                    val resposta = if (caminho == "/alvo") {
                        destinoAlcancado = true
                        "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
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
            val engine = OpenAiCompatibleTtsEngine()
            val saida = pasta.newFile("redir.mp3")
            val config = OpenAiTtsConfig(
                baseUrl = "http://127.0.0.1:${servidor.localPort}",
                apiKey = "sk-segredo"
            )
            val res = engine.synthesizeSync("Ola", "openai-alloy", config, 100, saida)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("302"))
            assertFalse(destinoAlcancado)
        } finally {
            runCatching { servidor.close() }
            worker.join(1_000L)
        }
    }
}
