package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val PAUSAS_POR_SEGUNDO = 10
private const val MS_POR_SEGUNDO_FALA = 1000f

internal fun ByteArray.segundosPcm16(taxa: Int): Float = (size / Short.SIZE_BYTES).toFloat() / taxa

/**
 * Duração menos o silêncio das bordas ([AnaliseDeBorda]), ou seja, o tempo em que o motor fala de fato.
 * Áudio todo mudo não tem fala: devolve 0, para não passar por fala normal.
 */
internal fun ByteArray.segundosDeFalaPcm16(taxa: Int): Float {
    if (all { it == 0.toByte() }) return 0f
    val borda = AnaliseDeBorda.analisar(this, taxa)
    return (segundosPcm16(taxa) - (borda.inicioMs + borda.fimMs) / MS_POR_SEGUNDO_FALA).coerceAtLeast(0f)
}

/** O cliente mantém o temporário sob seu controle mesmo se o processo nativo morrer no meio do WAV. */
internal fun publicarWavSupertonic(output: File, sintetizar: (File) -> String?): String? {
    val temp = File.createTempFile(".supertonic-", ".tmp", output.absoluteFile.parentFile)
    var publicado = false
    try {
        val erro = sintetizar(temp)
        if (erro == null) {
            Files.move(
                temp.toPath(), output.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
            publicado = true
        }
        return erro
    } finally {
        if (!publicado) temp.delete()
    }
}

/** Consome cada PCM16 antes de pedir o próximo. Só o cabeçalho depende do tamanho total. */
internal inline fun escreverWavSupertonic(
    trechos: Int,
    sampleRate: Int,
    output: File,
    pausarApos: (Int) -> Boolean = { true },
    sintetizar: (Int) -> ByteArray
): Int {
    require(trechos > 0)
    // Caminho comum da leitura guiada: uma frase, sem pausa nem reposicionamento do arquivo.
    if (trechos == 1) {
        val pcm = sintetizar(0)
        require(pcm.size % Short.SIZE_BYTES == 0 && pcm.size <= Int.MAX_VALUE - WAV_TAMANHO_FIXO_SEM_DADOS)
        FileOutputStream(output).use { fos ->
            fos.write(cabecalhoPcmMono(sampleRate, pcm.size))
            fos.write(pcm)
        }
        return pcm.size / Short.SIZE_BYTES
    }
    // O motor corta o silêncio final. Repor 0,1 s apenas entre as frases evita colá-las.
    val pausa = ByteArray(sampleRate / PAUSAS_POR_SEGUNDO * Short.SIZE_BYTES)
    var total = 0L
    FileOutputStream(output).use { fos ->
        fos.channel.position(HEADER_WAV_BYTES.toLong())
        for (indice in 0 until trechos) {
            val pcm = sintetizar(indice)
            require(pcm.size % Short.SIZE_BYTES == 0)
            val pausar = indice > 0 && pausarApos(indice - 1)
            total += pcm.size.toLong() + if (pausar) pausa.size else 0
            require(total <= Int.MAX_VALUE - WAV_TAMANHO_FIXO_SEM_DADOS)
            if (pausar) fos.write(pausa)
            fos.write(pcm)
        }
        fos.channel.position(0)
        fos.write(cabecalhoPcmMono(sampleRate, total.toInt()))
    }
    return total.toInt() / Short.SIZE_BYTES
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
