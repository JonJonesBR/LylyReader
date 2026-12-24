package com.jonjonesbr.audiobookgen.data

import java.io.File
import java.io.OutputStream
import java.io.Reader
import java.io.Writer
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

private const val LIMIAR_COMPRESSAO = 32 * 1024
private const val PRIMEIRO_BYTE_GZIP = 0x1f
private const val SEGUNDO_BYTE_GZIP = 0x8b

private class SaidaRapida(destino: OutputStream) : GZIPOutputStream(destino, DEFAULT_BUFFER_SIZE) {
    init {
        def.setLevel(Deflater.BEST_SPEED)
    }
}

/** O tamanho é uma estimativa em caracteres. Textos pequenos continuam em UTF-8 puro. */
internal fun File.gravarTextoCompacto(tamanho: Int, gravar: (Writer) -> Unit) {
    outputStream().use { arquivo ->
        val saida = if (tamanho >= LIMIAR_COMPRESSAO) SaidaRapida(arquivo) else arquivo
        saida.bufferedWriter().use(gravar)
    }
}

/** O prefixo distingue o gzip dos JSONs antigos. A amostra de idioma descomprime só o começo. */
internal fun <T> File.lerTextoCompacto(ler: (Reader) -> T): T = inputStream().buffered().use { arquivo ->
    arquivo.mark(2)
    val gzip = arquivo.read() == PRIMEIRO_BYTE_GZIP && arquivo.read() == SEGUNDO_BYTE_GZIP
    arquivo.reset()
    val entrada = if (gzip) GZIPInputStream(arquivo, DEFAULT_BUFFER_SIZE) else arquivo
    entrada.bufferedReader().use(ler)
}
