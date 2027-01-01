package com.jonjonesbr.audiobookgen.tts

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Configuração do motor TTS compatível com a API OpenAI (`/v1/audio/speech`).
 * Funciona com a OpenAI oficial (`gpt-4o-mini-tts`, `tts-1`, `tts-1-hd`) e com servidores
 * auto-hospedados na rede local (Kokoro-FastAPI, Speaches, OpenedAI-Speech, wrappers de
 * Chatterbox/F5/Qwen3, etc.).
 */
data class OpenAiTtsConfig(
    val baseUrl: String,
    val apiKey: String = "",
    val model: String = OpenAiCompatibleTtsEngine.DEFAULT_MODEL,
    val instructions: String = ""
)

/**
 * Cliente HTTP direto em Kotlin para endpoints compatíveis com OpenAI `/v1/audio/speech`,
 * sem novas dependências. Usado pela leitura guiada e pela conversão de audiobook via ponte.
 */
class OpenAiCompatibleTtsEngine {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 90_000
        private const val RITMO_BASE = 100f
        private const val SPEED_MIN = 0.25f
        private const val SPEED_MAX = 4.0f
        private const val BUFFER_COPIA_BYTES = 32 * 1024
        private const val TAMANHO_HASH_CACHE = 8
        private const val OCTETOS_IPV4 = 4
        private const val OCTETO_MAX = 255
        private const val PRIVADO_10 = 10
        private const val LOOPBACK_127 = 127
        private const val PRIVADO_172 = 172
        private const val PRIVADO_172_MIN = 16
        private const val PRIVADO_172_MAX = 31
        private const val PRIVADO_192 = 192
        private const val PRIVADO_192_SEG = 168
        private const val CGNAT_100 = 100
        private const val CGNAT_100_MIN = 64
        private const val CGNAT_100_MAX = 127
        private const val SUFIXO_AUDIO_SPEECH = "/audio/speech"
        private const val SUFIXO_V1_SPEECH = "/v1/audio/speech"
        private const val ERRO_HTTP_400 = 400
        private const val ERRO_HTTP_422 = 422
        private const val MAX_INSTRUCOES_RECUSADAS = 64

        const val PREFIXO_VOZ = "openai-"
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini-tts"
        const val MIN_AUDIO_BYTES = 500L

        private val SEPARADORES_VOZ = Regex("[,;\\r\\n]+")
        private val SUFIXOS_LAN = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")
        private val sha256PorThread = object : ThreadLocal<MessageDigest>() {
            override fun initialValue(): MessageDigest = MessageDigest.getInstance("SHA-256")
        }
        private val instrucoesRecusadas: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Velocidade enviada à API para o [ritmo] do app (em %), no intervalo 0.25–4.0 da spec OpenAI. */
        fun velocidade(ritmo: Int): Float = (ritmo / RITMO_BASE).coerceIn(SPEED_MIN, SPEED_MAX)

        /**
         * Normaliza a URL base para o endpoint `/audio/speech`:
         * - `https://api.openai.com` → `https://api.openai.com/v1/audio/speech`
         * - `https://api.openai.com/v1` → `https://api.openai.com/v1/audio/speech`
         * - `http://192.168.1.10:8880` → `http://192.168.1.10:8880/v1/audio/speech`
         * - `…/audio/speech` → mantido como está.
         */
        fun endpointFromBase(baseUrl: String): String {
            val limpo = baseUrl.trim().trimEnd('/')
            val path = runCatching { URI(limpo).path.orEmpty().trimEnd('/') }.getOrDefault("")
            return when {
                limpo.endsWith(SUFIXO_AUDIO_SPEECH, ignoreCase = true) -> limpo
                path.isEmpty() -> "$limpo$SUFIXO_V1_SPEECH"
                else -> "$limpo$SUFIXO_AUDIO_SPEECH"
            }
        }

        /**
         * Valida a URL base e devolve o endpoint pronto para POST.
         * Permite `https://` em qualquer host e `http://` apenas para hosts locais/LAN
         * (evita trafegar chave de API ou texto em claro na internet pública).
         */
        fun validarEndpoint(baseUrl: String): Result<String> {
            val limpo = baseUrl.trim()
            val uri = if (limpo.isNotEmpty()) runCatching { URI(limpo) }.getOrNull() else null
            val scheme = uri?.scheme?.lowercase().orEmpty()
            val host = uri?.host?.lowercase().orEmpty()
            val erro = when {
                limpo.isEmpty() -> IllegalStateException("openai url ausente")
                uri == null || scheme !in setOf("https", "http") || host.isBlank() ->
                    IllegalArgumentException("openai url invalida")
                scheme == "http" && !ehHostLocalOuLan(host) ->
                    IllegalArgumentException("openai http apenas rede local")
                else -> null
            }
            return if (erro != null) Result.failure(erro) else Result.success(endpointFromBase(limpo))
        }

        /** True quando há uma URL válida configurada (chave é opcional para servidores locais). */
        fun estaConfigurado(baseUrl: String): Boolean = validarEndpoint(baseUrl).isSuccess

        /**
         * True para localhost, domínios locais (`.local`, `.lan`, `.home`) e IPs privados/loopback/Tailscale.
         */
        fun ehHostLocalOuLan(host: String): Boolean {
            val limpo = host.trim().lowercase().removePrefix("[").removeSuffix("]")
            val ehIpv6Privado = limpo.contains(':') && (
                limpo == "::1" ||
                    limpo.startsWith("fe80:") ||
                    limpo.startsWith("fc") ||
                    limpo.startsWith("fd")
                )
            val ehLocal = limpo == "localhost" ||
                ehIpv6Privado ||
                SUFIXOS_LAN.any { limpo.endsWith(it) }
            return ehLocal || ehIpv4Privado(limpo)
        }

        private fun ehIpv4Privado(host: String): Boolean {
            val partes = host.split('.')
            if (partes.size != OCTETOS_IPV4) return false
            val octetos = partes.map { it.toIntOrNull() ?: -1 }
            val valido = octetos.all { it in 0..OCTETO_MAX }
            val a = octetos[0]
            val b = octetos[1]
            return valido && (
                a == PRIVADO_10 ||
                    a == LOOPBACK_127 ||
                    (a == PRIVADO_192 && b == PRIVADO_192_SEG) ||
                    (a == PRIVADO_172 && b in PRIVADO_172_MIN..PRIVADO_172_MAX) ||
                    (a == CGNAT_100 && b in CGNAT_100_MIN..CGNAT_100_MAX)
                )
        }

        /** Extrai nomes de vozes personalizadas informados em Ajustes (separados por vírgula ou quebra de linha). */
        fun parseVozesPersonalizadas(raw: String): List<String> =
            raw.split(SEPARADORES_VOZ)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

        /** Monta o JSON do corpo da requisição `/v1/audio/speech`. */
        fun montarCorpoJson(
            texto: String,
            voz: String,
            modelo: String,
            ritmo: Int,
            instrucoes: String
        ): JSONObject = JSONObject().apply {
            put("model", modelo.trim().ifBlank { DEFAULT_MODEL })
            put("input", texto)
            put("voice", voz)
            put("response_format", "mp3")
            put("speed", velocidade(ritmo).toDouble())
            val inst = instrucoes.trim()
            if (inst.isNotEmpty()) put("instructions", inst)
        }

        /** Token curto para a chave de cache: muda ao alterar URL, modelo ou instruções de estilo. */
        @OptIn(ExperimentalStdlibApi::class)
        fun revisaoCache(baseUrl: String, modelo: String, instrucoes: String): String {
            val chave = "${baseUrl.trim()}|${modelo.trim().ifBlank { DEFAULT_MODEL }}|${instrucoes.trim()}"
            val md = sha256PorThread.get() ?: MessageDigest.getInstance("SHA-256")
            val digest = md.digest(chave.toByteArray(Charsets.UTF_8))
            return "openai-" + digest.toHexString(0, TAMANHO_HASH_CACHE / 2)
        }

        internal fun deveRepetirSemInstrucoes(codigoHttp: Int, tinhaInstrucoes: Boolean): Boolean =
            tinhaInstrucoes && (codigoHttp == ERRO_HTTP_400 || codigoHttp == ERRO_HTTP_422)

        internal fun chaveInstrucoes(endpoint: String, modelo: String): String = "$endpoint|$modelo"

        internal fun registrarInstrucoesRecusadas(endpoint: String, modelo: String) {
            if (instrucoesRecusadas.size < MAX_INSTRUCOES_RECUSADAS) {
                instrucoesRecusadas.add(chaveInstrucoes(endpoint, modelo))
            }
        }

        internal fun instrucoesJaRecusadas(endpoint: String, modelo: String): Boolean =
            chaveInstrucoes(endpoint, modelo) in instrucoesRecusadas

        internal fun limparInstrucoesRecusadas() {
            instrucoesRecusadas.clear()
        }
    }

    private class ErroHttp(val codigo: Int, mensagem: String) : IOException(mensagem)

    /** Sintetiza [texto] com a voz [voiceId], gravando o MP3 retornado em [outFile]. */
    @Suppress("TooGenericExceptionCaught")
    fun synthesizeSync(
        texto: String,
        voiceId: String,
        config: OpenAiTtsConfig,
        ritmo: Int,
        outFile: File
    ): Result<Unit> = try {
        val endpoint = validarEndpoint(config.baseUrl).getOrThrow()
        val vozReal = voiceId.removePrefix(PREFIXO_VOZ)
        val modelo = config.model.trim().ifBlank { DEFAULT_MODEL }
        val instrucoes = config.instructions.trim()
        val apiKey = config.apiKey.trim()
        val enviarInstrucoes = instrucoes.isNotEmpty() && !instrucoesJaRecusadas(endpoint, modelo)
        try {
            val corpo = montarCorpoJson(texto, vozReal, modelo, ritmo, if (enviarInstrucoes) instrucoes else "")
            enviarPedido(endpoint, apiKey, corpo, outFile)
        } catch (e: ErroHttp) {
            if (!deveRepetirSemInstrucoes(e.codigo, enviarInstrucoes)) throw e
            val corpoSemInstrucoes = montarCorpoJson(texto, vozReal, modelo, ritmo, "")
            enviarPedido(endpoint, apiKey, corpoSemInstrucoes, outFile)
            registrarInstrucoesRecusadas(endpoint, modelo)
        }
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun enviarPedido(endpoint: String, apiKey: String, body: JSONObject, outFile: File) {
        val conn = abrirConexao(endpoint, apiKey)
        var concluido = false
        try {
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use { it.write(payload) }
            verificarResposta(conn, apiKey)?.let { throw it }
            salvarAudio(conn, outFile)
            concluido = true
        } finally {
            // Só fecha o socket se a leitura falhou; após drenar inputStream, o pool HTTP/1.1 reaproveita a conexão.
            if (!concluido) conn.disconnect()
        }
    }

    private fun abrirConexao(endpoint: String, apiKey: String): HttpURLConnection {
        val url = URI(endpoint).toURL()
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "audio/mpeg")
            if (apiKey.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
        }
    }

    private fun verificarResposta(conn: HttpURLConnection, apiKey: String): IOException? {
        val code = conn.responseCode
        if (code == HttpURLConnection.HTTP_OK) return null
        val erro = lerCorpoDeErroHttp(conn.errorStream, apiKey)
        return ErroHttp(code, "openai http $code: $erro")
    }

    private fun salvarAudio(conn: HttpURLConnection, outFile: File) {
        outFile.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output, BUFFER_COPIA_BYTES) }
        }
        if (!outFile.exists() || outFile.length() < MIN_AUDIO_BYTES) {
            throw IOException("openai retornou audio vazio")
        }
    }
}
