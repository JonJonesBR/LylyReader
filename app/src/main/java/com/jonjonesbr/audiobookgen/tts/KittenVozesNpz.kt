package com.jonjonesbr.audiobookgen.tts

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Leitor mínimo de arquivos `.npz` (NumPy ZIP) para carregar os vetores de estilo `[N, 256]`
 * (`float32`, little-endian) de `voices_pt.npz` do KittenTTS 2 sem depender de Python.
 */
internal object KittenVozesNpz {
    private val MAGIC_NPY = byteArrayOf(
        0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(),
    )
    private val REGEX_SHAPE = Regex("'shape'\\s*:\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)")

    /** Carrega `(dadosFlat, numLinhas)` da voz [chaveVoz] dentro de [arquivoNpz]. */
    fun carregarEstilo(arquivoNpz: File, chaveVoz: String): Pair<FloatArray, Int> {
        ZipFile(arquivoNpz).use { zip ->
            val entrada = zip.getEntry("$chaveVoz.npy")
                ?: error("voz '$chaveVoz' não encontrada em ${arquivoNpz.name}")
            val bytes = zip.getInputStream(entrada).use { it.readBytes() }
            return decodificarNpy2D(bytes)
        }
    }

    /** Decodifica um `.npy` v1.0 ou v2.0 2D (`<f4`, C-order) para `(FloatArray, numLinhas)`. */
    fun decodificarNpy2D(bytes: ByteArray): Pair<FloatArray, Int> {
        require(bytes.size >= CABECALHO_MIN_V1) { "arquivo .npy truncado" }
        for (i in MAGIC_NPY.indices) {
            require(bytes[i] == MAGIC_NPY[i]) { "cabeçalho .npy inválido" }
        }
        val versaoMaior = bytes[IDX_VERSAO_MAIOR].toInt() and BYTE_MASK
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val (inicioDados, headerLen) = when (versaoMaior) {
            1 -> {
                val len = buf.getShort(CABECALHO_PREFIXO_V1 - 2).toInt() and USHORT_MASK
                (CABECALHO_PREFIXO_V1 + len) to len
            }
            2 -> {
                require(bytes.size >= CABECALHO_PREFIXO_V2) { "arquivo .npy v2 truncado" }
                val len = buf.getInt(CABECALHO_PREFIXO_V2 - BYTES_INT)
                (CABECALHO_PREFIXO_V2 + len) to len
            }
            else -> error("versão .npy não suportada: $versaoMaior")
        }
        val posHeader = inicioDados - headerLen
        val header = String(bytes, posHeader, headerLen, Charsets.US_ASCII)
        require(header.contains("'<f4'") || header.contains("\"<f4\"")) {
            "dtype inesperado no .npy: $header"
        }
        val match = REGEX_SHAPE.find(header) ?: error("shape 2D ausente no .npy: $header")
        val linhas = match.groupValues[1].toInt()
        val colunas = match.groupValues[2].toInt()
        val totalFloats = linhas * colunas
        val esperadoBytes = inicioDados + totalFloats * Float.SIZE_BYTES
        require(bytes.size >= esperadoBytes) {
            "dados .npy incompletos: ${bytes.size} < $esperadoBytes"
        }
        val floats = FloatArray(totalFloats)
        buf.position(inicioDados)
        buf.asFloatBuffer().get(floats)
        return floats to linhas
    }

    /** Copia a linha [indice] para [destino] sem alocar novo array. */
    fun copiarLinha(dados: FloatArray, indice: Int, destino: FloatArray) {
        val dim = destino.size
        val inicio = indice * dim
        require(inicio >= 0 && inicio + dim <= dados.size) {
            "índice de estilo fora do intervalo: $indice"
        }
        dados.copyInto(destino, destinationOffset = 0, startIndex = inicio, endIndex = inicio + dim)
    }

    /** Extrai a linha [indice] de tamanho [dim] do vetor achatado. */
    fun extrairLinha(dados: FloatArray, indice: Int, dim: Int = KittenTokens.DIM_ESTILO): FloatArray =
        FloatArray(dim).also { copiarLinha(dados, indice, it) }

    private const val IDX_VERSAO_MAIOR = 6
    private const val CABECALHO_PREFIXO_V1 = 10
    private const val CABECALHO_PREFIXO_V2 = 12
    private const val CABECALHO_MIN_V1 = CABECALHO_PREFIXO_V1
    private const val BYTE_MASK = 0xFF
    private const val USHORT_MASK = 0xFFFF
    private const val BYTES_INT = 4
}
