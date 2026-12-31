package com.jonjonesbr.audiobookgen.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/** Autoridade do provedor de armazenamento do aparelho (pastas escolhidas pelo usuário e pastas de mídia). */
const val AUTORIDADE_ARMAZENAMENTO = "com.android.externalstorage.documents"

/**
 * Um URI do DocumentsProvider já separado em partes: a [autoridade], o id da árvore ([idArvore], null quando
 * o URI é só de documento) e o id do documento. Numa permissão persistida de árvore, o [idDocumento] é o da raiz.
 */
data class PartesDeUriSaf(val autoridade: String, val idArvore: String?, val idDocumento: String)

/**
 * Decide se o [alvo] é um documento que o app pode tocar: ele tem de estar numa árvore com permissão persistida
 * ou ter a própria permissão persistida. Na forma `tree/<id>/document/<docid>`, a árvore nomeada tem de ser a
 * permitida (o provedor recusa documento fora dela ao abrir). Na forma só de documento, o id tem de ser a raiz
 * ou ficar abaixo dela. A autoridade tem de ser a mesma, então um URI de outro provedor não passa por coincidência.
 */
fun uriSafPermitida(alvo: PartesDeUriSaf, permitidas: List<PartesDeUriSaf>): Boolean =
    permitidas.any { permitida ->
        permitida.autoridade == alvo.autoridade && (
            if (permitida.idArvore == null) permitida.idDocumento == alvo.idDocumento
            else arvoreAceita(alvo, permitida)
        )
    }

/**
 * Com árvore no URI, vale a árvore nomeada: ids de provedores como o de downloads são opacos (ex.: "msf:123"),
 * então não se compara prefixo. Sem árvore, o id do documento tem de ficar abaixo da raiz.
 */
private fun arvoreAceita(alvo: PartesDeUriSaf, arvore: PartesDeUriSaf): Boolean {
    if (alvo.idArvore != null) return alvo.idArvore == arvore.idArvore
    return estaDentro(alvo.idDocumento, raiz = arvore.idDocumento)
}

/** Id igual à [raiz] ou abaixo dela. A raiz de um volume ("primary:") já termina em dois-pontos, sem barra extra. */
internal fun estaDentro(idDocumento: String, raiz: String): Boolean {
    if (idDocumento == raiz) return true
    val prefixo = if (raiz.endsWith(':')) raiz else "$raiz/"
    return idDocumento.startsWith(prefixo)
}

/** Vale para URI de um provedor SAF que o app usa: o armazenamento e a autoridade da pasta de destino escolhida. */
fun ehUriSafDoApp(uri: Uri, pastaDestino: Uri?): Boolean =
    uri.authority.orEmpty() in setOfNotNull(AUTORIDADE_ARMAZENAMENTO, pastaDestino?.authority)

/**
 * Confere o [uri] contra as permissões de leitura persistidas do aparelho ([resolver]). Sem permissão persistida
 * que cubra o documento, o URI é recusado.
 */
fun uriSafPermitidaNoAparelho(resolver: ContentResolver, uri: Uri): Boolean {
    val alvo = partesDeUriSaf(uri) ?: return false
    val permitidas = resolver.persistedUriPermissions
        .filter { it.isReadPermission }
        .mapNotNull { permissaoSafDoUri(it.uri) }
    return uriSafPermitida(alvo, permitidas)
}

/** Separa um URI de documento. Null quando não é de documento (ex.: URI de árvore sem documento). */
internal fun partesDeUriSaf(uri: Uri): PartesDeUriSaf? = runCatching {
    val arvore = if (uri.pathSegments.firstOrNull() == "tree") DocumentsContract.getTreeDocumentId(uri) else null
    PartesDeUriSaf(uri.authority.orEmpty(), arvore, DocumentsContract.getDocumentId(uri))
}.getOrNull()

/** Separa uma permissão persistida: de árvore (a raiz é o próprio id da árvore) ou de documento. */
internal fun permissaoSafDoUri(uri: Uri): PartesDeUriSaf? = runCatching {
    if (uri.pathSegments.firstOrNull() == "tree") {
        val raiz = DocumentsContract.getTreeDocumentId(uri)
        PartesDeUriSaf(uri.authority.orEmpty(), raiz, raiz)
    } else {
        PartesDeUriSaf(uri.authority.orEmpty(), null, DocumentsContract.getDocumentId(uri))
    }
}.getOrNull()
