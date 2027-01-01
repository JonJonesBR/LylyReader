package com.jonjonesbr.audiobookgen.tts

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Síntese via API oficial da ElevenLabs (https://elevenlabs.io/docs/api-reference), usando a
 * chave própria do usuário — sem passar pelo Python/Chaquopy (chamada HTTP simples, não precisa
 * de nenhum pacote pip novo).
 */
class ElevenLabsTtsEngine {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val RITMO_BASE = 100f
        // ElevenLabs só aceita "speed" no intervalo 0.7–1.2 em voice_settings.
        private const val SPEED_MIN = 0.7f
        private const val SPEED_MAX = 1.2f
        /**
         * Eleven v3: o modelo da ElevenLabs com mais emoção e entonação, com português. Ele não aceita velocidade,
         * então só é usado com o ritmo em 100%; com outro ritmo, e se a conta ou a voz não aceitar o v3, a fala
         * sai no Multilingual v2 (o modelo de antes), que respeita o ritmo.
         */
        const val MODEL_ID = "eleven_v3"
        const val MODEL_ID_RESERVA = "eleven_multilingual_v2"
        const val MIN_AUDIO_BYTES = 500L
        private const val BUFFER_COPIA_BYTES = 32 * 1024

        /** Depois de uma recusa do v3, as próximas falas vão direto ao modelo reserva (até o app fechar). */
        @Volatile private var v3Recusado = false

        /**
         * Recusa do modelo, e não da chave ou da cota: 400, 404 e 422 (pedido que o v3 não aceita).
         * 401/403 (chave) e 429 (limite) valem para qualquer modelo, então não adianta tentar outro.
         */
        internal fun deveTentarReserva(codigoHttp: Int): Boolean = codigoHttp in CODIGOS_RECUSA_DO_MODELO

        /** Velocidade enviada à API para o [ritmo] do app (em %), dentro do que a ElevenLabs aceita. */
        internal fun velocidade(ritmo: Int): Float = (ritmo / RITMO_BASE).coerceIn(SPEED_MIN, SPEED_MAX)

        /** Modelo que vai gerar a fala com este [ritmo]: o v3 só no ritmo normal e enquanto não foi recusado. */
        fun modeloPara(ritmo: Int): String =
            if (velocidade(ritmo) == 1f && !v3Recusado) MODEL_ID else MODEL_ID_RESERVA

        private val CODIGOS_RECUSA_DO_MODELO = setOf(400, 404, 422)
    }

    /** Erro HTTP com o código, para decidir se vale tentar o modelo reserva. */
    private class ErroHttp(val codigo: Int, mensagem: String) : IOException(mensagem)

    /** Sintetiza [texto] com a voz [voiceId], escrevendo o MP3 retornado em [outFile]. */
    // A chamada de rede pode falhar de várias formas (IOException de conexão/leitura,
    // JSONException, IllegalStateException da validação da chave) — captura ampla
    // intencional pra sempre devolver Result.failure em vez de propagar.
    @Suppress("TooGenericExceptionCaught")
    fun synthesizeSync(texto: String, voiceId: String, apiKey: String, ritmo: Int, outFile: File): Result<Unit> =
        try {
            check(apiKey.isNotBlank()) { "chave elevenlabs ausente" }
            val pedido = Pedido(texto, voiceId, apiKey, ritmo, outFile)
            val primeiro = modeloPara(ritmo)
            try {
                sintetizarCom(primeiro, pedido)
            } catch (e: ErroHttp) {
                if (primeiro != MODEL_ID || !deveTentarReserva(e.codigo)) throw e
                v3Recusado = true
                sintetizarCom(MODEL_ID_RESERVA, pedido)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }

    private class Pedido(val texto: String, val voiceId: String, val apiKey: String, val ritmo: Int, val outFile: File)

    private fun sintetizarCom(modelo: String, pedido: Pedido) {
        val conn = abrirConexao(pedido.voiceId, pedido.apiKey)
        var concluido = false
        try {
            enviarCorpo(conn, modelo, pedido.texto, pedido.ritmo)
            verificarResposta(conn, pedido.apiKey)?.let { throw it }
            salvarAudio(conn, pedido.outFile)
            concluido = true
        } finally {
            if (!concluido) conn.disconnect()
        }
    }

    private fun abrirConexao(voiceId: String, apiKey: String): HttpURLConnection {
        val url = URI("https://api.elevenlabs.io/v1/text-to-speech/$voiceId").toURL()
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("xi-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "audio/mpeg")
        }
    }

    private fun enviarCorpo(conn: HttpURLConnection, modelo: String, texto: String, ritmo: Int) {
        val body = JSONObject().apply {
            put("text", texto)
            put("model_id", modelo)
            // O v3 não tem velocidade (e só é usado com o ritmo normal); o v2 recebe o ritmo do app.
            if (modelo != MODEL_ID) put("voice_settings", JSONObject().put("speed", velocidade(ritmo)))
        }
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(payload.size)
        conn.outputStream.use { it.write(payload) }
    }

    private fun verificarResposta(conn: HttpURLConnection, apiKey: String): IOException? {
        val code = conn.responseCode
        if (code == HttpURLConnection.HTTP_OK) return null
        val erro = lerCorpoDeErroHttp(conn.errorStream, apiKey)
        return ErroHttp(code, "elevenlabs http $code: $erro")
    }

    private fun salvarAudio(conn: HttpURLConnection, outFile: File) {
        outFile.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output, BUFFER_COPIA_BYTES) }
        }
        if (!outFile.exists() || outFile.length() < MIN_AUDIO_BYTES) {
            throw IOException("elevenlabs retornou audio vazio")
        }
    }
}
