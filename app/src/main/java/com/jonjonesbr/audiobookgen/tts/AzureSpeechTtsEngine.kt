package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

/** Configuração do motor Azure Speech (BYOK): chave de assinatura e região do recurso (ex.: `brazilsouth`). */
data class AzureSpeechConfig(
    val apiKey: String,
    val region: String
)

/**
 * Cliente HTTP direto em Kotlin para a API REST do Azure AI Speech (`/cognitiveservices/v1`),
 * usando SSML e MP3 24 kHz 48 kbps mono sem novas dependências.
 */
class AzureSpeechTtsEngine {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 90_000
        private const val RITMO_BASE = 100
        private const val RITMO_MIN = 50
        private const val RITMO_MAX = 200
        private const val BUFFER_COPIA_BYTES = 32 * 1024
        private const val TAB_CODE = 0x09
        private const val LF_CODE = 0x0A
        private const val CR_CODE = 0x0D
        private const val ESPACO_CODE = 0x20

        const val PREFIXO_VOZ = "azure-"
        const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
        const val MIN_AUDIO_BYTES = 500L

        private val PADRAO_REGIAO = Regex("^[a-z0-9-]{2,40}$")
        private val PADRAO_IDIOMA_VOZ = Regex("^([a-z]{2,3}-[A-Z]{2})-")

        fun normalizarRegiao(region: String): String = region.trim().lowercase(Locale.ROOT)

        fun regiaoValida(region: String): Boolean = PADRAO_REGIAO.matches(normalizarRegiao(region))

        fun estaConfigurado(apiKey: String, region: String): Boolean =
            apiKey.trim().isNotEmpty() && regiaoValida(region)

        fun endpointParaRegiao(region: String): Result<String> {
            val limpa = normalizarRegiao(region)
            val erro = when {
                limpa.isEmpty() -> IllegalStateException("azure regiao ausente")
                !PADRAO_REGIAO.matches(limpa) -> IllegalArgumentException("azure regiao invalida")
                else -> null
            }
            return if (erro != null) {
                Result.failure(erro)
            } else {
                Result.success("https://$limpa.tts.speech.microsoft.com/cognitiveservices/v1")
            }
        }

        /** Converte o [ritmo] do app (em %) para o atributo `rate` do SSML (ex.: `+20%`, `-15%`, `0%`). */
        fun taxaProsodia(ritmo: Int): String {
            val delta = ritmo.coerceIn(RITMO_MIN, RITMO_MAX) - RITMO_BASE
            return if (delta >= 0) "+$delta%" else "$delta%"
        }

        /** Extrai o código de idioma (`pt-BR`, `en-US`, etc.) do ShortName da voz Azure. */
        fun idiomaDaVoz(vozReal: String): String =
            PADRAO_IDIOMA_VOZ.find(vozReal)?.groupValues?.get(1) ?: "en-US"

        /** Escapa caracteres XML e remove caracteres de controle inválidos em XML 1.0. */
        fun escaparXml(texto: String): String = buildString(texto.length) {
            for (ch in texto) {
                val code = ch.code
                val permitido = code == TAB_CODE || code == LF_CODE || code == CR_CODE || code >= ESPACO_CODE
                if (!permitido) continue
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }

        /** Monta o payload SSML 1.0 esperado pelo endpoint do Azure Speech. */
        fun montarSsml(texto: String, vozReal: String, ritmo: Int): String {
            val idioma = idiomaDaVoz(vozReal)
            val textoSeguro = escaparXml(texto)
            val corpoVoz = if (ritmo == RITMO_BASE) {
                textoSeguro
            } else {
                "<prosody rate='${taxaProsodia(ritmo)}'>$textoSeguro</prosody>"
            }
            return "<speak version='1.0' xml:lang='$idioma' xmlns='http://www.w3.org/2001/10/synthesis'>" +
                "<voice name='${escaparXml(vozReal)}'>$corpoVoz</voice>" +
                "</speak>"
        }
    }

    /** Sintetiza [texto] com a voz [voiceId], gravando o MP3 retornado em [outFile]. */
    fun synthesizeSync(
        texto: String,
        voiceId: String,
        config: AzureSpeechConfig,
        ritmo: Int,
        outFile: File
    ): Result<Unit> = synthesizeComEndpoint(texto, voiceId, config, ritmo, outFile, endpointOverride = null)

    @Suppress("TooGenericExceptionCaught")
    internal fun synthesizeComEndpoint(
        texto: String,
        voiceId: String,
        config: AzureSpeechConfig,
        ritmo: Int,
        outFile: File,
        endpointOverride: String?
    ): Result<Unit> = try {
        val chave = config.apiKey.trim()
        require(chave.isNotEmpty()) { "azure chave ausente" }
        val endpoint = endpointOverride ?: endpointParaRegiao(config.region).getOrThrow()
        val vozReal = voiceId.removePrefix(PREFIXO_VOZ)
        val ssml = montarSsml(texto, vozReal, ritmo)
        enviarPedido(endpoint, chave, ssml, outFile)
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun enviarPedido(endpoint: String, apiKey: String, ssml: String, outFile: File) {
        val conn = abrirConexao(endpoint, apiKey)
        var concluido = false
        try {
            val payload = ssml.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use { it.write(payload) }
            verificarResposta(conn, apiKey)?.let { throw it }
            salvarAudio(conn, outFile)
            concluido = true
        } finally {
            // Preserva keep-alive HTTP/1.1 quando o corpo foi drenado com sucesso.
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
            setRequestProperty("Ocp-Apim-Subscription-Key", apiKey)
            setRequestProperty("Content-Type", "application/ssml+xml; charset=utf-8")
            setRequestProperty("X-Microsoft-OutputFormat", OUTPUT_FORMAT)
            setRequestProperty("User-Agent", "LylyReader")
        }
    }

    private fun verificarResposta(conn: HttpURLConnection, apiKey: String): IOException? {
        val code = conn.responseCode
        if (code == HttpURLConnection.HTTP_OK) return null
        val erro = lerCorpoDeErroHttp(conn.errorStream, apiKey)
        return IOException("azure http $code: $erro")
    }

    private fun salvarAudio(conn: HttpURLConnection, outFile: File) {
        outFile.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output, BUFFER_COPIA_BYTES) }
        }
        if (!outFile.exists() || outFile.length() < MIN_AUDIO_BYTES) {
            throw IOException("azure retornou audio vazio")
        }
    }
}
