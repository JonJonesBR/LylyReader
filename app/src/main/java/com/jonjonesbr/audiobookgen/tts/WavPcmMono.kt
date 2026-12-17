package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val PAUSAS_POR_SEGUNDO = 10

internal fun ByteArray.segundosPcm16(taxa: Int): Float = (size / Short.SIZE_BYTES).toFloat() / taxa

/** O JNI já entrega PCM16 mono little-endian. Grava cada trecho sem reconverter nem copiar o áudio completo. */
internal fun escreverWavSupertonic(partes: List<ByteArray>, sampleRate: Int, output: File): Int {
    require(partes.all { it.size % Short.SIZE_BYTES == 0 })
    // O motor corta o silêncio final. Repor 0,1 s apenas entre as frases evita colá-las.
    val pausa = ByteArray(if (partes.size > 1) sampleRate / PAUSAS_POR_SEGUNDO * Short.SIZE_BYTES else 0)
    val total = partes.sumOf { it.size.toLong() } + pausa.size.toLong() * (partes.size - 1)
    require(total <= Int.MAX_VALUE - WAV_TAMANHO_FIXO_SEM_DADOS)
    val dataSize = total.toInt()
    FileOutputStream(output).use { fos ->
        fos.write(cabecalhoPcmMono(sampleRate, dataSize))
        partes.forEachIndexed { indice, pcm ->
            if (indice > 0) fos.write(pausa)
            fos.write(pcm)
        }
    }
    return dataSize / Short.SIZE_BYTES
}

private const val HEADER_WAV_BYTES = 44
private const val WAV_FMT_CHUNK_BYTES = 16
private const val WAV_BITS_POR_AMOSTRA = 16
private const val WAV_TAMANHO_FIXO_SEM_DADOS = 36
private const val WAV_AUDIO_FORMAT_PCM = 1
private const val WAV_CANAIS_MONO = 1
private const val WAV_BYTES_POR_AMOSTRA = 2
private const val WAV_BLOCK_ALIGN = 2

internal fun cabecalhoPcmMono(sampleRate: Int, dataSize: Int): ByteArray {
    return ByteBuffer.allocate(HEADER_WAV_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(dataSize + WAV_TAMANHO_FIXO_SEM_DADOS)
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(WAV_FMT_CHUNK_BYTES)
        putShort(WAV_AUDIO_FORMAT_PCM.toShort())
        putShort(WAV_CANAIS_MONO.toShort())
        putInt(sampleRate)
        putInt(sampleRate * WAV_BYTES_POR_AMOSTRA)
        putShort(WAV_BLOCK_ALIGN.toShort())
        putShort(WAV_BITS_POR_AMOSTRA.toShort())
        put("data".toByteArray())
        putInt(dataSize)
    }.array()
}
