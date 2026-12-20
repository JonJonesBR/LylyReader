package com.jonjonesbr.audiobookgen.domain

import android.net.Uri
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.io.OutputStream

internal interface PortaSaf {
    fun criarDocumento(pastaUri: Uri, mimeType: String, nome: String): Uri?
    fun abrirSaida(uri: Uri): OutputStream?
    fun removerDocumento(uri: Uri): Boolean
}

internal class ExcecaoEscritaSaf(
    causa: Throwable,
    val limpezaRecusada: Boolean
) : IOException(causa.message ?: causa::class.simpleName, causa)

internal data class ResultadoLoteSaf(
    val gravados: Int,
    val total: Int,
    val falhas: Int,
    val limpezasRecusadas: Int
)

/**
 * Grava em um documento SAF recém-criado por `createDocument`. Só conclui após fechar o stream.
 * Em falha tenta remover apenas [documentoCriado], preservando a causa e sinalizando se a limpeza foi recusada.
 */
internal fun gravarDocumentoSafRecemCriado(
    documentoCriado: Uri,
    abrirSaida: (Uri) -> OutputStream?,
    removerDocumento: (Uri) -> Boolean,
    escrever: (OutputStream) -> Unit
): Uri = runCatching {
    val out = abrirOuFalhar(documentoCriado, abrirSaida)
    out.use { saida -> escrever(saida) }
    documentoCriado
}.getOrElse { erro ->
    val limpo = tentarRemoverDocumentoSaf(documentoCriado, removerDocumento)
    if (erro is CancellationException) throw erro
    throw ExcecaoEscritaSaf(erro, limpezaRecusada = !limpo)
}

private fun abrirOuFalhar(uri: Uri, abrirSaida: (Uri) -> OutputStream?): OutputStream =
    abrirSaida(uri) ?: throw IOException("Falha ao abrir saída do documento SAF.")

internal fun exportarTextosViaPorta(
    porta: PortaSaf,
    pastaDestino: Uri,
    arquivos: List<Pair<String, String>>,
    verificarCancelamento: () -> Unit = {}
): ResultadoLoteSaf {
    var gravados = 0
    var falhas = 0
    var limpezasRecusadas = 0
    for ((nomeArquivo, conteudo) in arquivos) {
        verificarCancelamento()
        val erro = gravarItemSaf(porta, pastaDestino, nomeArquivo, conteudo, verificarCancelamento)
        if (erro == null) {
            gravados++
        } else {
            falhas++
            if (erro.limpezaRecusada) limpezasRecusadas++
        }
    }
    return ResultadoLoteSaf(gravados, arquivos.size, falhas, limpezasRecusadas)
}

private fun gravarItemSaf(
    porta: PortaSaf,
    pastaDestino: Uri,
    nomeArquivo: String,
    conteudo: String,
    verificarCancelamento: () -> Unit
): ExcecaoEscritaSaf? {
    val fileUri = porta.criarDocumento(pastaDestino, "text/plain", nomeArquivo)
        ?: return ExcecaoEscritaSaf(IOException("Falha ao criar documento SAF."), limpezaRecusada = false)
    return runCatching {
        gravarDocumentoSafRecemCriado(
            documentoCriado = fileUri,
            abrirSaida = porta::abrirSaida,
            removerDocumento = porta::removerDocumento
        ) { out ->
            out.write(conteudo.toByteArray(Charsets.UTF_8))
            verificarCancelamento()
        }
        null
    }.getOrElse { erro ->
        if (erro is CancellationException) throw erro
        val causa = if (erro is ExcecaoEscritaSaf) erro.cause else erro
        if (causa is SecurityException) throw causa
        if (erro is ExcecaoEscritaSaf) erro else ExcecaoEscritaSaf(erro, limpezaRecusada = false)
    }
}

private fun tentarRemoverDocumentoSaf(uri: Uri, removerDocumento: (Uri) -> Boolean): Boolean =
    runCatching { removerDocumento(uri) }.getOrDefault(false)
