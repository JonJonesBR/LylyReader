package com.jonjonesbr.audiobookgen.domain

import android.net.Uri
import java.io.File
import java.io.IOException

private const val MAX_TENTATIVAS_NOME_LEGADO = 1000

internal fun nomeComSufixoNumerico(nome: String, tentativa: Int): String {
    if (tentativa == 0) return nome
    val ponto = nome.lastIndexOf('.')
    return if (ponto > 0) {
        "${nome.substring(0, ponto)} ($tentativa)${nome.substring(ponto)}"
    } else {
        "$nome ($tentativa)"
    }
}

internal fun reservarArquivoExclusivo(diretorio: File, nomeDestino: String): File {
    for (tentativa in 0..MAX_TENTATIVAS_NOME_LEGADO) {
        val candidato = File(diretorio, nomeComSufixoNumerico(nomeDestino, tentativa))
        if (candidato.createNewFile()) return candidato
    }
    throw IOException("Não foi possível reservar nome único em Downloads.")
}

/**
 * Copia [mp3] para [diretorio] reservando um nome exclusivo com [File.createNewFile] para não
 * sobrescrever homônimos existentes. Em erro ou cancelamento, remove apenas a reserva criada
 * nesta operação.
 */
internal fun copiarParaDiretorioLegado(
    mp3: File,
    diretorio: File,
    nomeDestino: String,
    verificarCancelamento: () -> Unit = {}
): Uri {
    if (!diretorio.exists() && !diretorio.mkdirs()) {
        throw IOException("Pasta de destino indisponível.")
    }
    if (!diretorio.isDirectory) {
        throw IOException("Pasta de destino inválida.")
    }
    val reservado = reservarArquivoExclusivo(diretorio, nomeDestino)
    var concluido = false
    try {
        mp3.inputStream().use { entrada ->
            reservado.outputStream().use { saida ->
                copiarEmBlocos(entrada, saida, verificarCancelamento)
            }
        }
        concluido = true
        return Uri.fromFile(reservado)
    } finally {
        if (!concluido) runCatching { reservado.delete() }
    }
}
