package com.jonjonesbr.audiobookgen.tts

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.abs

private const val BYTES_POR_BLOCO = 32 * 1024
private const val BITS_POR_BYTE = 8
private const val MS_POR_SEGUNDO = 1000
private const val RIFF_FIXO = 36
private const val CABECALHO_WAV_BYTES = 44

internal fun escreverWav16BitMono(samples: FloatArray, sampleRate: Int, output: File) =
    escreverPartesWav(listOf(samples), sampleRate, output)

/** Usa o mesmo ganho para todas as frases e mantém o arredondamento da pausa em amostras inteiras. */
internal fun escreverComLimiteDePico(
    partes: List<FloatArray>, taxa: Int, arquivo: File, pausaMs: Int, picoMaximo: Float
) {
    var pico = 0f
    for (parte in partes) {
        for (amostra in parte) pico = maxOf(pico, abs(amostra))
    }
    val ganho = if (pico <= picoMaximo) 1f else picoMaximo / pico
    escreverPartesWav(partes, taxa, arquivo, pausaMs * taxa / MS_POR_SEGUNDO, ganho)
}

/** PCM16 little-endian. Evita concatenar as frases em outro FloatArray e guardar o WAV inteiro na memória. */
internal fun escreverPartesWav(
    partes: List<FloatArray>, taxa: Int, arquivo: File, pausaAmostras: Int = 0, ganho: Float = 1f
) {
    val total = partes.sumOf { it.size.toLong() } + pausaAmostras.toLong() * partes.lastIndex.coerceAtLeast(0)
    val bytes = total * Short.SIZE_BYTES
    require(bytes in 0L..(Int.MAX_VALUE - RIFF_FIXO).toLong())
    val buffer = ByteArray(minOf(bytes.toInt(), BYTES_POR_BLOCO))
    val pausa = if (partes.size > 1) ByteArray(pausaAmostras * Short.SIZE_BYTES) else byteArrayOf()
    arquivo.outputStream().use { saida ->
        saida.write(cabecalhoPcmMono(taxa, bytes.toInt()))
        partes.forEachIndexed { indice, parte ->
            if (indice > 0 && pausa.isNotEmpty()) saida.write(pausa)
            saida.gravarPcm(parte, parte.size, ganho, buffer)
        }
    }
}

private fun OutputStream.gravarPcm(parte: FloatArray, quantidade: Int, ganho: Float, buffer: ByteArray) {
    var n = 0
    for (i in 0 until quantidade) {
        val valor = ((parte[i] * ganho).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
        buffer[n++] = valor.toByte()
        buffer[n++] = (valor shr BITS_POR_BYTE).toByte()
        if (n == buffer.size) {
            write(buffer)
            n = 0
        }
    }
    if (n > 0) write(buffer, 0, n)
}

/**
 * Grava PCM16 mono em fluxo direto para disco sem acumular todos os blocos na memória;
 * o cabeçalho WAV de 44 bytes é preenchido ao concluir [finalizar].
 */
internal class GravadorWavMono(arquivo: File, private val taxa: Int) : Closeable {
    private val saida = FileOutputStream(arquivo)
    private val buffer = ByteArray(BYTES_POR_BLOCO)
    private var totalBytes = 0L
    private var fechado = false

    init {
        saida.channel.position(CABECALHO_WAV_BYTES.toLong())
    }

    val temAmostras: Boolean
        get() = totalBytes > 0L

    fun escrever(parte: FloatArray, ganho: Float = 1f) = escrever(parte, parte.size, ganho)

    fun escrever(parte: FloatArray, quantidade: Int, ganho: Float = 1f) {
        if (quantidade <= 0) return
        val incremento = quantidade.toLong() * Short.SIZE_BYTES
        require(totalBytes + incremento <= (Int.MAX_VALUE - RIFF_FIXO).toLong())
        saida.gravarPcm(parte, quantidade, ganho, buffer)
        totalBytes += incremento
    }

    fun escreverSilencio(amostras: Int) {
        if (amostras <= 0) return
        val incremento = amostras.toLong() * Short.SIZE_BYTES
        require(totalBytes + incremento <= (Int.MAX_VALUE - RIFF_FIXO).toLong())
        buffer.fill(0)
        var restante = incremento.toInt()
        while (restante > 0) {
            val bloco = minOf(restante, buffer.size)
            saida.write(buffer, 0, bloco)
            restante -= bloco
        }
        totalBytes += incremento
    }

    fun finalizar(): Long {
        if (!fechado) {
            fechado = true
            saida.channel.position(0)
            saida.write(cabecalhoPcmMono(taxa, totalBytes.toInt()))
            saida.close()
        }
        return totalBytes
    }

    override fun close() {
        if (!fechado) {
            fechado = true
            saida.close()
        }
    }
}

/**
 * Sintetiza e grava [quantidade] trechos em [arquivo] com pausa de [pausaAmostras] entre eles.
 * Retorna o índice do primeiro trecho sem áudio, ou null quando todos foram gravados.
 */
internal inline fun gravarTrechosWav(
    arquivo: File,
    taxa: Int,
    pausaAmostras: Int,
    quantidade: Int,
    gerar: (Int) -> FloatArray?
): Int? {
    GravadorWavMono(arquivo, taxa).use { gravador ->
        for (i in 0 until quantidade) {
            val amostras = gerar(i)
            if (amostras == null || amostras.isEmpty()) return i
            if (i > 0) gravador.escreverSilencio(pausaAmostras)
            gravador.escrever(amostras)
        }
        gravador.finalizar()
    }
    return null
}
