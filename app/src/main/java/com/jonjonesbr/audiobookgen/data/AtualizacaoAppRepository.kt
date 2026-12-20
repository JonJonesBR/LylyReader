package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.InfoAtualizacao
import com.jonjonesbr.audiobookgen.domain.VerificadorDeAtualizacao
import com.jonjonesbr.audiobookgen.tts.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Consulta o GitHub Releases de `JonJonesBR/LylyReader` e baixa o APK para `cacheDir/atualizacoes/`.
 */
object AtualizacaoAppRepository {
    private const val URL_LATEST = "https://api.github.com/repos/JonJonesBR/LylyReader/releases/latest"
    private const val TIMEOUT_CONEXAO_MS = 10_000
    private const val TIMEOUT_LEITURA_MS = 15_000
    private const val MAX_JSON_BYTES = 1024 * 1024
    private const val BUFFER_BYTES = 16 * 1024
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299
    private const val CEM_POR_CENTO = 100L
    private const val PASTA_ATUALIZACOES = "atualizacoes"

    suspend fun buscarUltimaRelease(): Result<InfoAtualizacao?> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(URL_LATEST).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_CONEXAO_MS
                readTimeout = TIMEOUT_LEITURA_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "LylyReader-Android")
            }
            try {
                val code = conn.responseCode
                if (code !in HTTP_OK_MIN..HTTP_OK_MAX) {
                    throw IOException("HTTP $code")
                }
                val texto = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    lerTextoLimitado(reader, MAX_JSON_BYTES)
                }
                VerificadorDeAtualizacao.parseReleaseJson(texto)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun lerTextoLimitado(reader: java.io.Reader, maxChars: Int): String {
        val sb = StringBuilder()
        val buf = CharArray(BUFFER_BYTES)
        var lidos = reader.read(buf)
        while (lidos >= 0 && sb.length < maxChars) {
            val usar = minOf(lidos, maxChars - sb.length)
            sb.append(buf, 0, usar)
            lidos = if (sb.length < maxChars) reader.read(buf) else -1
        }
        return sb.toString()
    }

    suspend fun baixarApk(
        context: Context,
        info: InfoAtualizacao,
        onProgresso: (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        if (info.sha256 == null) {
            return@withContext Result.failure(IOException("A publicação não informa um SHA-256 válido para o APK"))
        }
        val limiteBytes = runCatching {
            validarTamanhoEsperado(info.tamanhoBytes, -1L)
        }.getOrElse { return@withContext Result.failure(it) }
        val pasta = File(context.cacheDir, PASTA_ATUALIZACOES).apply {
            if (exists()) listFiles()?.forEach { it.delete() } else mkdirs()
        }
        // O nome vem da tag da release: sem filtrar, uma tag com "/" ou ".." sairia da pasta.
        val destino = File(pasta, VerificadorDeAtualizacao.nomeDoArquivoApk(info.versao))
        val parcial = File(pasta, "${destino.name}.part")
        val conn = (URL(info.urlApk).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_CONEXAO_MS
            readTimeout = TIMEOUT_LEITURA_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LylyReader-Android")
        }
        try {
            val code = conn.responseCode
            if (code !in HTTP_OK_MIN..HTTP_OK_MAX) throw IOException("HTTP $code")
            val totalProgresso = validarTamanhoEsperado(limiteBytes, conn.contentLengthLong)
            copiarComLimite(conn.inputStream, parcial, limiteBytes, totalProgresso, onProgresso)
            conferirApkBaixado(parcial, info)
            if (destino.exists()) destino.delete()
            if (!parcial.renameTo(destino)) throw IOException("Falha ao salvar APK")
            Result.success(destino)
        } catch (e: CancellationException) {
            parcial.delete()
            throw e
        } catch (e: IOException) {
            parcial.delete()
            Result.failure(e)
        } finally {
            conn.disconnect()
        }
    }

    /** Só entrega ao instalador após conferir o SHA-256 publicado e, se informado, o tamanho. */
    internal fun conferirApkBaixado(apk: File, info: InfoAtualizacao) {
        if (info.tamanhoBytes > 0L && apk.length() != info.tamanhoBytes) {
            throw IOException("APK com ${apk.length()} bytes, esperado ${info.tamanhoBytes}")
        }
        if (info.sha256 == null || sha256Hex(apk) != info.sha256) {
            throw IOException("SHA-256 do APK ausente ou diferente do publicado no GitHub")
        }
    }

    /**
     * Valida o tamanho publicado do asset ([tamanhoEsperado]) e, quando presente, compara com
     * o `Content-Length` da resposta antes de iniciar a cópia.
     */
    internal fun validarTamanhoEsperado(tamanhoEsperado: Long, contentLength: Long): Long {
        if (tamanhoEsperado <= 0L) {
            throw IOException("A publicação não informa um tamanho válido para o APK")
        }
        if (contentLength > 0L && contentLength != tamanhoEsperado) {
            throw IOException("Content-Length ($contentLength) difere do tamanho esperado ($tamanhoEsperado)")
        }
        return if (contentLength > 0L) contentLength else tamanhoEsperado
    }

    internal suspend fun copiarComLimite(
        entrada: java.io.InputStream,
        parcial: File,
        limiteBytes: Long,
        totalProgresso: Long,
        onProgresso: (Int) -> Unit,
    ) {
        entrada.use { stream ->
            parcial.outputStream().use { saida ->
                copiarFluxoComLimite(stream, saida, limiteBytes, totalProgresso, onProgresso)
            }
        }
    }

    private suspend fun copiarFluxoComLimite(
        stream: java.io.InputStream,
        saida: java.io.OutputStream,
        limiteBytes: Long,
        totalProgresso: Long,
        onProgresso: (Int) -> Unit,
    ) {
        var baixado = 0L
        val buf = ByteArray(BUFFER_BYTES)
        var n = stream.read(buf)
        while (n >= 0) {
            currentCoroutineContext().ensureActive()
            val novoTotal = baixado + n
            if (novoTotal > limiteBytes) {
                throw IOException("Transferência excedeu o limite esperado de $limiteBytes bytes")
            }
            saida.write(buf, 0, n)
            baixado = novoTotal
            notificarProgresso(baixado, totalProgresso, onProgresso)
            n = stream.read(buf)
        }
    }

    private fun notificarProgresso(baixado: Long, total: Long, onProgresso: (Int) -> Unit) {
        if (total <= 0L) return
        val pct = ((baixado * CEM_POR_CENTO) / total).toInt().coerceIn(0, CEM_POR_CENTO.toInt())
        onProgresso(pct)
    }
}
