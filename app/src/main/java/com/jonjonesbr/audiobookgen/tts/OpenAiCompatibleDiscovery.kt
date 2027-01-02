package com.jonjonesbr.audiobookgen.tts

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Atalho de preenchimento para servidores TTS compatíveis com a API OpenAI. */
data class PresetServidorOpenAi(
    val url: String,
    val modelo: String
)

/** Resultado do teste de conexão com um servidor OpenAI-compatível. */
data class ResultadoTesteOpenAi(
    val vozes: List<String>,
    val modelos: List<String>
)

/**
 * Presets rápidos e descoberta de vozes/modelos (`GET /v1/audio/voices` e `GET /v1/models`)
 * para servidores compatíveis com OpenAI TTS (OpenAI oficial, Kokoro-FastAPI, Speaches,
 * OpenedAI-Speech e wrappers locais em LAN).
 */
object OpenAiCompatibleDiscovery {
    private const val TEST_CONNECT_TIMEOUT_MS = 10_000
    private const val TEST_READ_TIMEOUT_MS = 15_000
    private const val MAX_RESPONSE_BYTES = 256 * 1024
    private const val BUFFER_BYTES = 8 * 1024
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_METHOD_NOT_ALLOWED = 405
    private const val HTTP_NOT_IMPLEMENTED = 501
    private const val SUFIXO_SPEECH = "/audio/speech"
    private const val SUFIXO_VOICES = "/audio/voices"
    private const val SUFIXO_MODELS = "/models"
    private const val SUFIXO_V1 = "/v1"

    private val PISTAS_MODELO_TTS = listOf("tts", "kokoro", "speech", "piper", "chatterbox", "f5", "qwen")

    val PRESET_OPENAI = PresetServidorOpenAi(
        url = OpenAiCompatibleTtsEngine.DEFAULT_BASE_URL,
        modelo = OpenAiCompatibleTtsEngine.DEFAULT_MODEL
    )

    val PRESET_LAN = PresetServidorOpenAi(
        url = "http://192.168.1.100:8880/v1",
        modelo = "kokoro"
    )

    private sealed class RespostaGet {
        data class Ok(val corpo: String) : RespostaGet()
        data class Recusado(val codigo: Int) : RespostaGet()
        data class Ausente(val codigo: Int) : RespostaGet()
        data class Erro(val erro: IOException) : RespostaGet()
    }

    /** Normaliza a URL base removendo `/audio/speech` (se colado completo) e garantindo `/v1` na raiz. */
    fun urlBaseApi(baseUrl: String): String {
        val limpo = baseUrl.trim().trimEnd('/')
        val semSpeech = if (limpo.endsWith(SUFIXO_SPEECH, ignoreCase = true)) {
            limpo.dropLast(SUFIXO_SPEECH.length).trimEnd('/')
        } else {
            limpo
        }
        val path = runCatching { URI(semSpeech).path.orEmpty().trimEnd('/') }.getOrDefault("")
        return if (path.isEmpty()) "$semSpeech$SUFIXO_V1" else semSpeech
    }

    /** Devolve o par `(endpointVozes, endpointModelos)` para a URL base informada. */
    fun endpointsDescoberta(baseUrl: String): Pair<String, String> {
        val base = urlBaseApi(baseUrl)
        return "$base$SUFIXO_VOICES" to "$base$SUFIXO_MODELS"
    }

    /**
     * Extrai nomes de vozes de respostas JSON comuns em servidores OpenAI-compatíveis:
     * `{"voices": ["pf_dora", ...]}`, `{"voices": [{"id": "..."}]}`, `{"data": [...]}` ou array raiz.
     */
    fun extrairVozesDeJson(json: String): List<String> =
        extrairIdsDeJson(json, listOf("voices", "data"))

    /** Extrai ids de modelos de `GET /v1/models` (`{"data": [{"id": "..."}]}` ou `{"models": [...]}`). */
    fun extrairModelosDeJson(json: String): List<String> =
        extrairIdsDeJson(json, listOf("data", "models"))

    /** Mescla vozes já digitadas pelo usuário com as vozes descobertas no servidor, sem duplicar. */
    fun mesclarVozesDescobertas(atual: String, descobertas: List<String>): String {
        val existentes = OpenAiCompatibleTtsEngine.parseVozesPersonalizadas(atual)
        val novas = descobertas.map { it.trim() }.filter { it.isNotEmpty() }
        return (existentes + novas).distinct().joinToString(", ")
    }

    /** Escolhe um modelo provável de TTS dentre os devolvidos pelo servidor (ou o primeiro disponível). */
    fun sugerirModelo(modelos: List<String>): String? {
        val limpos = modelos.map { it.trim() }.filter { it.isNotEmpty() }
        return limpos.firstOrNull { modelo ->
            val minusculo = modelo.lowercase()
            PISTAS_MODELO_TTS.any { it in minusculo }
        } ?: limpos.firstOrNull()
    }

    /**
     * Testa conexão e tenta descobrir vozes (`/audio/voices`) e modelos (`/models`).
     * Reaproveita a validação de segurança do motor (HTTPS público ou HTTP apenas em LAN).
     */
    fun testarConexaoSync(baseUrl: String, apiKey: String): Result<ResultadoTesteOpenAi> {
        val falhaValidacao = OpenAiCompatibleTtsEngine.validarEndpoint(baseUrl).exceptionOrNull()
        if (falhaValidacao != null) return Result.failure(falhaValidacao)
        val chave = apiKey.trim()
        val (urlVozes, urlModelos) = endpointsDescoberta(baseUrl)
        val respVozes = fazerGet(urlVozes, chave)
        val respModelos = if (respVozes is RespostaGet.Recusado) respVozes else fazerGet(urlModelos, chave)
        return when {
            respVozes is RespostaGet.Recusado -> Result.failure(IOException("openai http ${respVozes.codigo}"))
            respModelos is RespostaGet.Recusado -> Result.failure(IOException("openai http ${respModelos.codigo}"))
            respVozes is RespostaGet.Ok || respModelos is RespostaGet.Ok -> {
                val vozes = if (respVozes is RespostaGet.Ok) {
                    extrairVozesDeJson(respVozes.corpo)
                } else {
                    emptyList()
                }
                val modelos = if (respModelos is RespostaGet.Ok) {
                    extrairModelosDeJson(respModelos.corpo)
                } else {
                    emptyList()
                }
                Result.success(ResultadoTesteOpenAi(vozes = vozes, modelos = modelos))
            }
            else -> {
                val erro = (respModelos as? RespostaGet.Erro)?.erro
                    ?: (respVozes as? RespostaGet.Erro)?.erro
                    ?: IOException("openai http ${(respModelos as? RespostaGet.Ausente)?.codigo ?: HTTP_NOT_FOUND}")
                Result.failure(erro)
            }
        }
    }

    private fun fazerGet(endpoint: String, apiKey: String): RespostaGet = try {
        val conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = TEST_CONNECT_TIMEOUT_MS
            readTimeout = TEST_READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_OK -> RespostaGet.Ok(lerCorpoLimitado(conn))
                HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> RespostaGet.Recusado(code)
                HTTP_NOT_FOUND, HTTP_METHOD_NOT_ALLOWED, HTTP_NOT_IMPLEMENTED -> RespostaGet.Ausente(code)
                else -> RespostaGet.Erro(IOException("openai http $code"))
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: IOException) {
        RespostaGet.Erro(e)
    } catch (e: IllegalArgumentException) {
        RespostaGet.Erro(IOException(e.message ?: "openai url invalida", e))
    }

    private fun lerCorpoLimitado(conn: HttpURLConnection): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_BYTES)
        conn.inputStream.use { input ->
            var total = 0
            while (total < MAX_RESPONSE_BYTES) {
                val maxLer = minOf(buf.size, MAX_RESPONSE_BYTES - total)
                val lidos = input.read(buf, 0, maxLer)
                if (lidos <= 0) break
                out.write(buf, 0, lidos)
                total += lidos
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun extrairIdsDeJson(json: String, chavesPreferidas: List<String>): List<String> {
        val texto = json.trim()
        val array = if (texto.isEmpty()) {
            null
        } else {
            runCatching {
                if (texto.startsWith("[")) {
                    JSONArray(texto)
                } else {
                    val obj = JSONObject(texto)
                    chavesPreferidas.firstNotNullOfOrNull { obj.optJSONArray(it) }
                }
            }.getOrNull()
        }
        val resultado = linkedSetOf<String>()
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.opt(i)
                val id = when (item) {
                    is String -> item.trim()
                    is JSONObject -> item.optString("id", "").trim()
                        .ifEmpty { item.optString("voice_id", "").trim() }
                        .ifEmpty { item.optString("name", "").trim() }
                    else -> ""
                }
                if (id.isNotEmpty()) resultado += id
            }
        }
        return resultado.toList()
    }
}
