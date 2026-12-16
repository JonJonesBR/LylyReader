package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.io.RandomAccessFile

/** Offset (a partir do início do arquivo) e tamanho declarado do subchunk "data" de um WAV. */
internal data class WavDataChunk(val dataOffset: Long, val dataSize: Long)

/**
 * Localiza o subchunk "data" real dentro de um WAV, em vez de assumir um header fixo de 44
 * bytes: motores TTS diferentes (ex.: alguns motores de terceiros) podem escrever chunks
 * extras (ex.: "fact", "LIST") antes de "data".
 *
 * Os tamanhos são lidos sem sinal. Lidos com sinal, um tamanho corrompido acima de 2 GB virava
 * negativo, o offset voltava para o mesmo chunk e a leitura não terminava nunca.
 */
internal object ChunkDataWav {
    // Header RIFF fixo: "RIFF"(4) + tamanho(4) + "WAVE"(4).
    private const val RIFF_HEADER_SIZE = 12
    // Id de chunk tem 4 bytes; o cabeçalho de cada subchunk tem 8 (id 4 + tamanho 4).
    private const val WAV_ID_TAMANHO = 4
    private const val WAV_CHUNK_HEADER_TAMANHO = 8

    fun localizar(file: File): WavDataChunk? = RandomAccessFile(file, "r").use { raf ->
        if (cabecalhoRiffValido(raf)) procurarData(raf) else null
    }

    private fun cabecalhoRiffValido(raf: RandomAccessFile): Boolean {
        if (raf.length() < RIFF_HEADER_SIZE) return false
        val riffHeader = ByteArray(RIFF_HEADER_SIZE)
        raf.readFully(riffHeader)
        return String(riffHeader, 0, WAV_ID_TAMANHO, Charsets.US_ASCII) == "RIFF" &&
            String(riffHeader, RIFF_HEADER_SIZE - WAV_ID_TAMANHO, WAV_ID_TAMANHO, Charsets.US_ASCII) == "WAVE"
    }

    private fun procurarData(raf: RandomAccessFile): WavDataChunk? {
        var offset = RIFF_HEADER_SIZE.toLong()
        val chunkHeader = ByteArray(WAV_CHUNK_HEADER_TAMANHO)
        var achado: WavDataChunk? = null
        // O offset sempre avança pelo menos 8 bytes, então o laço termina no fim do arquivo.
        while (achado == null && offset + WAV_CHUNK_HEADER_TAMANHO <= raf.length()) {
            raf.seek(offset)
            raf.readFully(chunkHeader)
            val chunkSize = leUInt32(chunkHeader, WAV_ID_TAMANHO)
            val dataStart = offset + WAV_CHUNK_HEADER_TAMANHO
            if (String(chunkHeader, 0, WAV_ID_TAMANHO, Charsets.US_ASCII) == "data") {
                achado = WavDataChunk(dataStart, chunkSize)
            } else {
                // Chunks têm padding de 1 byte se o tamanho for ímpar (regra do formato RIFF).
                offset = dataStart + chunkSize + (chunkSize and 1L)
            }
        }
        return achado
    }

    /** Inteiro little-endian de 32 bits sem sinal. Os literais são a definição do formato. */
    @Suppress("MagicNumber")
    private fun leUInt32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
}
