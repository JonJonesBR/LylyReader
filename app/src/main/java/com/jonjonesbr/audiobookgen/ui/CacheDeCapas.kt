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
