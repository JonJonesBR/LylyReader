package com.jonjonesbr.audiobookgen.ui

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers

/** Limite por memória ocupada, inclusive para capas muito altas ou largas. */
internal class CacheDeCapas(limiteKb: Int) : LruCache<String, Bitmap>(limiteKb) {
    override fun sizeOf(key: String, value: Bitmap): Int {
        val bytes = maxOf(value.byteCount, value.allocationByteCount).toLong()
        return ((bytes + BYTES_KB - 1) / BYTES_KB).toInt().coerceAtLeast(1)
    }

    companion object {
        private const val BYTES_KB = 1024
        private const val CARGAS_LOCAIS = 2
        private const val LIVROS_KB = 6 * 1024
        private const val AUDIOBOOKS_KB = 4 * 1024
        private const val BUSCA_KB = 4 * 1024
        val livros = CacheDeCapas(LIVROS_KB)
        val audiobooks = CacheDeCapas(AUDIOBOOKS_KB)
        val busca = CacheDeCapas(BUSCA_KB)
        val leituraLocal = Dispatchers.IO.limitedParallelism(CARGAS_LOCAIS)

        fun reduzir() {
            for (cache in listOf(livros, audiobooks, busca)) cache.trimToSize(cache.maxSize() / 2)
        }

        fun limpar() {
            livros.evictAll()
            audiobooks.evictAll()
            busca.evictAll()
        }
    }
}

/**
 * JPEGs são opacos: decodificar em `RGB_565` corta pela metade a RAM de capas (2 bytes/px em vez
 * de 4) sem perda perceptível. Formatos que podem trazer alfa (PNG, WebP, etc.) mantêm `ARGB_8888`.
 */
internal fun configPreferidaParaCapa(mimeType: String?): Bitmap.Config =
    if (mimeType.equals("image/jpeg", ignoreCase = true) || mimeType.equals("image/jpg", ignoreCase = true)) {
        Bitmap.Config.RGB_565
    } else {
        Bitmap.Config.ARGB_8888
    }
