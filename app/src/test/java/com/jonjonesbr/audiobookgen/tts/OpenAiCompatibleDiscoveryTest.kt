package com.jonjonesbr.audiobookgen.tts

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class OpenAiCompatibleDiscoveryTest {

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
        val servidor = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        servidor.createContext("/v1/audio/voices") { ex ->
            val bytes = """{"voices": ["pf_dora", "pm_alex"]}""".toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        servidor.createContext("/v1/models") { ex ->
            val bytes = """{"data": [{"id": "kokoro"}]}""".toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        servidor.start()
        try {
            val base = "http://127.0.0.1:${servidor.address.port}"
            val res = OpenAiCompatibleDiscovery.testarConexaoSync(base, "").getOrThrow()
            assertEquals(listOf("pf_dora", "pm_alex"), res.vozes)
            assertEquals(listOf("kokoro"), res.modelos)
        } finally {
            servidor.stop(0)
        }
    }

    @Test
    fun `testarConexaoSync aceita servidor sem endpoint de vozes e reprova 401`() {
        val servidor = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        servidor.createContext("/v1/audio/voices") { ex ->
            ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        servidor.createContext("/v1/models") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth == "Bearer ok") {
                val bytes = """{"data": [{"id": "gpt-4o-mini-tts"}]}""".toByteArray()
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            } else {
                ex.sendResponseHeaders(401, -1)
                ex.close()
            }
        }
        servidor.start()
        try {
            val base = "http://127.0.0.1:${servidor.address.port}/v1"
            val ok = OpenAiCompatibleDiscovery.testarConexaoSync(base, "ok").getOrThrow()
            assertTrue(ok.vozes.isEmpty())
            assertEquals(listOf("gpt-4o-mini-tts"), ok.modelos)

            val recusado = OpenAiCompatibleDiscovery.testarConexaoSync(base, "errada")
            assertTrue(recusado.isFailure)
            assertTrue(recusado.exceptionOrNull()?.message.orEmpty().contains("401"))
        } finally {
            servidor.stop(0)
        }
    }
}
