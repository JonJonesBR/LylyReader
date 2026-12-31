package com.jonjonesbr.audiobookgen.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI

/**
 * Devolve a URL da capa a baixar, sempre em https: "http://" vira "https://"; qualquer outro
 * esquema (ou URL sem host, vazia, inválida) devolve null.
 */
internal fun urlSeguraDaCapa(url: String): String? {
    val candidata = if (url.startsWith("http://", ignoreCase = true)) {
        "https://" + url.substring("http://".length)
    } else {
        url
    }
    val uri = runCatching { URI(candidata) }.getOrNull() ?: return null
    val seguro = uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    return if (seguro) candidata else null
}

/**
 * Miniaturas de capa da busca de livros. Imagens de ~2–10 KB: cache em memória e carga simples (sem
 * biblioteca de imagens, que seria dependência nova). Falha = sem capa, nunca erro para o usuário.
 */
object CapaLoader {
    private const val MAX_BYTES = 300 * 1024
    private const val TIMEOUT_MS = 10_000
    private const val DOWNLOADS_SIMULTANEOS = 3
    private const val LADO_MAX_PX = 192
    private const val USER_AGENT = "LylyReader/1 (leitor de audiobooks; contato via GitHub JonJonesBR/LylyReader)"

    private val cache = CacheDeCapas.busca
    private val downloads = Dispatchers.IO.limitedParallelism(DOWNLOADS_SIMULTANEOS)

    fun emCache(url: String): Bitmap? = cache.get(url)

    @Suppress("TooGenericExceptionCaught")
    suspend fun carregar(url: String): Bitmap? = cache.get(url) ?: withContext(downloads) {
        try {
            cache.get(url)?.let { return@withContext it }
            // Capa só por https; http vira https e o que não for https (ftp, lixo) nem é baixado.
            val segura = urlSeguraDaCapa(url) ?: return@withContext null
            // Sem instanceFollowRedirects=false: o HttpURLConnection já não segue redirecionamento
            // de https para http, então a resposta vira não-200 e a capa fica sem imagem.
            val conn = (URI(segura).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
                val bytes = conn.inputStream.use { entrada ->
                    val saida = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val n = entrada.read(buffer)
                        if (n < 0) break
                        if (saida.size() + n > MAX_BYTES) return@withContext null
                        saida.write(buffer, 0, n)
                    }
                    saida.toByteArray()
                }
                val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
                var amostra = 1
                while (limites.outWidth / (amostra * 2) >= LADO_MAX_PX && limites.outHeight / (amostra * 2) >= LADO_MAX_PX) {
                    amostra *= 2
                }
                val opcoes = BitmapFactory.Options().apply {
                    inSampleSize = amostra
                    inPreferredConfig = configPreferidaParaCapa(limites.outMimeType)
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opcoes)?.also { cache.put(url, it) }
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
