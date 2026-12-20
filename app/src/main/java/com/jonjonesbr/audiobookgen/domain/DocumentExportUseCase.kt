package com.jonjonesbr.audiobookgen.domain

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

data class ExportResult(val destUri: Uri, val nomePasta: String)

/**
 * MIME do áudio exportado pelos primeiros bytes: contêiner MP4 (cabeçalho "ftyp" nos bytes 4..8) é audio/mp4, o resto
 * (MP3 de verdade ou WAV com nome .mp3) segue audio/mpeg, como antes.
 */
internal fun mimeDoAudioExportado(primeirosBytes: ByteArray): String =
    if (primeirosBytes.size >= 8 && String(primeirosBytes, 4, 4, Charsets.US_ASCII) == "ftyp") MIME_M4A else MIME_MP3

internal const val MIME_M4A = "audio/mp4"
internal const val MIME_MP3 = "audio/mpeg"

/**
 * Nome do arquivo exportado. Com MIME audio/mp4 (AAC) a extensão vira `.m4a`, para o MediaStore não gerar
 * "livro.mp3.m4a". Outros MIMEs mantêm o nome original.
 */
internal fun nomeDoArquivoExportado(nome: String, mime: String): String {
    if (mime != MIME_M4A) return nome
    val base = nome.replace(Regex("\\.mp3$", RegexOption.IGNORE_CASE), "").ifEmpty { "audiobook" }
    return "$base.m4a"
}

/** Nome sem a extensão de áudio do audiolivro (.mp3 ou .m4a), para mostrar na biblioteca. */
internal fun semExtensaoDeAudio(nome: String): String = nome.removeSuffix(".mp3").removeSuffix(".m4a")

private fun lerInicioDoArquivo(arquivo: File): ByteArray {
    val inicio = ByteArray(12)
    val lidos = runCatching { arquivo.inputStream().use { it.read(inicio) } }.getOrDefault(0)
    return if (lidos > 0) inicio.copyOf(lidos) else ByteArray(0)
}

/** MIME para ACTION_SEND/VIEW: pelo conteúdo do [arquivo] local; senão pelo tipo do [uri]; senão audio/mpeg. */
internal fun mimeParaCompartilhar(context: Context, uri: Uri?, arquivo: File?): String {
    if (arquivo != null && arquivo.isFile) return mimeDoAudioExportado(lerInicioDoArquivo(arquivo))
    val tipo = uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
    return if (tipo != null && tipo.startsWith("audio/")) tipo else MIME_MP3
}

sealed class ExportStatus {
    data class Sucesso(val result: ExportResult) : ExportStatus()
    data class Erro(val mensagem: String) : ExportStatus()
}

internal interface PortaDownloadsMediaStore {
    fun inserir(values: ContentValues): Uri?
    fun abrirSaida(uri: Uri): OutputStream?
    fun publicar(uri: Uri, values: ContentValues): Int
    fun remover(uri: Uri): Int
}

private const val BUFFER_COPIA = 64 * 1024

/**
 * Grava em MediaStore (Downloads) garantindo publicação atômica: fecha antes de publicar, exige
 * `update == 1` e remove somente a URI inserida se não chegou a publicar (sem mascarar o erro primário).
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal fun publicarNoMediaStore(
    porta: PortaDownloadsMediaStore,
    mp3: File,
    nomeDestino: String,
    mimeType: String,
    verificarCancelamento: () -> Unit = {}
): Uri? {
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, nomeDestino)
        put(MediaStore.Downloads.MIME_TYPE, mimeType)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = porta.inserir(values) ?: return null
    var publicado = false
    try {
        val out = porta.abrirSaida(uri) ?: throw IOException("Falha ao abrir saída em Downloads.")
        out.use { saida ->
            mp3.inputStream().use { entrada -> copiarEmBlocos(entrada, saida, verificarCancelamento) }
        }
        verificarCancelamento()
        val update = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        val atualizadas = porta.publicar(uri, update)
        if (atualizadas != 1) throw IOException("Publicação em Downloads atualizou $atualizadas linha(s).")
        publicado = true
        return uri
    } finally {
        if (!publicado) removerSemMascarar(porta, uri)
    }
}

private fun copiarEmBlocos(
    entrada: InputStream,
    saida: OutputStream,
    verificarCancelamento: () -> Unit
) {
    val buffer = ByteArray(BUFFER_COPIA)
    while (true) {
        verificarCancelamento()
        val lidos = entrada.read(buffer)
        if (lidos < 0) break
        saida.write(buffer, 0, lidos)
    }
}

private fun removerSemMascarar(porta: PortaDownloadsMediaStore, uri: Uri) {
    try {
        porta.remover(uri)
    } catch (_: IOException) {
        // Preserva o erro primário da publicação.
    } catch (_: RuntimeException) {
        // Preserva o erro primário da publicação.
    }
}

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
): Uri {
    var concluido = false
    try {
        val out = abrirSaida(documentoCriado)
            ?: throw IOException("Falha ao abrir saída do documento SAF.")
        out.use { saida -> escrever(saida) }
        concluido = true
        return documentoCriado
    } catch (e: CancellationException) {
        if (!concluido) tentarRemoverDocumentoSaf(documentoCriado, removerDocumento)
        throw e
    } catch (e: IOException) {
        throw ExcecaoEscritaSaf(e, !tentarRemoverDocumentoSaf(documentoCriado, removerDocumento))
    } catch (e: SecurityException) {
        throw ExcecaoEscritaSaf(e, !tentarRemoverDocumentoSaf(documentoCriado, removerDocumento))
    } catch (e: IllegalArgumentException) {
        throw ExcecaoEscritaSaf(e, !tentarRemoverDocumentoSaf(documentoCriado, removerDocumento))
    }
}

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
        val fileUri = porta.criarDocumento(pastaDestino, "text/plain", nomeArquivo)
        if (fileUri == null) {
            falhas++
        } else {
            try {
                gravarDocumentoSafRecemCriado(
                    documentoCriado = fileUri,
                    abrirSaida = porta::abrirSaida,
                    removerDocumento = porta::removerDocumento
                ) { out ->
                    out.write(conteudo.toByteArray(Charsets.UTF_8))
                    verificarCancelamento()
                }
                gravados++
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExcecaoEscritaSaf) {
                if (e.cause is SecurityException) throw e.cause as SecurityException
                falhas++
                if (e.limpezaRecusada) limpezasRecusadas++
            }
        }
    }
    return ResultadoLoteSaf(gravados, arquivos.size, falhas, limpezasRecusadas)
}

private fun tentarRemoverDocumentoSaf(uri: Uri, removerDocumento: (Uri) -> Boolean): Boolean = try {
    removerDocumento(uri)
} catch (_: IOException) {
    false
} catch (_: RuntimeException) {
    false
}

/**
 * UseCase responsável por toda a lógica de IO de exportação do MP3 gerado.
 * Isola MediaStore (Downloads) e operações SAF da camada de apresentação.
 * Sempre executa em Dispatchers.IO e retorna Result para tratamento de erros na ViewModel.
 */
class DocumentExportUseCase(private val context: Context) {

    private val contentResolver = context.contentResolver

    /** [mimeType] ausente: MIME pelo conteúdo do arquivo (MP4/AAC vira audio/mp4; o resto segue audio/mpeg). */
    suspend fun exportar(mp3: File, pastaSafUri: Uri?, mimeType: String? = null): Result<ExportResult> =
        withContext(Dispatchers.IO) {
            val contextoCorrotina = coroutineContext
            val verificarCancelamento = { contextoCorrotina.ensureActive() }
            runCatching {
                val mime = mimeType ?: mimeDoAudioExportado(lerInicioDoArquivo(mp3))
                val nomeDestino = nomeDoArquivoExportado(mp3.name, mime)
                val destUri =
                    if (pastaSafUri != null) {
                        copiarParaSafFolder(mp3, nomeDestino, pastaSafUri, mime, verificarCancelamento)
                            ?: throw IOException(context.getString(R.string.export_falha_criar_saf))
                    } else {
                        copiarParaDownloads(mp3, nomeDestino, mime, verificarCancelamento)
                            ?: throw IOException(context.getString(R.string.export_falha_copiar_downloads))
                    }
                val nomePasta =
                    if (pastaSafUri != null) resolverNomePastaSaf(context, pastaSafUri) else "Downloads"
                ExportResult(destUri, nomePasta)
            }.onFailure { erro ->
                if (erro is CancellationException) throw erro
            }
        }

    private fun copiarParaDownloads(
        mp3: File,
        nomeDestino: String,
        mimeType: String,
        verificarCancelamento: () -> Unit
    ): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            copiarParaDownloadsViaMediaStore(mp3, nomeDestino, mimeType, verificarCancelamento)
        } else {
            copiarParaDownloadsLegado(mp3, nomeDestino)
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun copiarParaDownloadsViaMediaStore(
        mp3: File,
        nomeDestino: String,
        mimeType: String,
        verificarCancelamento: () -> Unit
    ): Uri? = publicarNoMediaStore(
        porta = object : PortaDownloadsMediaStore {
            override fun inserir(values: ContentValues): Uri? =
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)

            override fun abrirSaida(uri: Uri): OutputStream? = contentResolver.openOutputStream(uri)

            override fun publicar(uri: Uri, values: ContentValues): Int =
                contentResolver.update(uri, values, null, null)

            override fun remover(uri: Uri): Int = contentResolver.delete(uri, null, null)
        },
        mp3 = mp3,
        nomeDestino = nomeDestino,
        mimeType = mimeType,
        verificarCancelamento = verificarCancelamento
    )

    @Suppress("DEPRECATION")
    private fun copiarParaDownloadsLegado(mp3: File, nomeDestino: String): Uri {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        downloadDir.mkdirs()
        val dest = File(downloadDir, nomeDestino)
        mp3.copyTo(dest, overwrite = true)
        return Uri.fromFile(dest)
    }

    private fun copiarParaSafFolder(
        mp3: File,
        nomeDestino: String,
        folderUri: Uri,
        mimeType: String,
        verificarCancelamento: () -> Unit
    ): Uri? {
        val docUri =
            DocumentsContract.buildDocumentUriUsingTree(
                folderUri,
                DocumentsContract.getTreeDocumentId(folderUri)
            )
        val fileUri =
            DocumentsContract.createDocument(contentResolver, docUri, mimeType, nomeDestino)
                ?: return null
        return gravarDocumentoSafRecemCriado(
            documentoCriado = fileUri,
            abrirSaida = contentResolver::openOutputStream,
            removerDocumento = { uri -> DocumentsContract.deleteDocument(contentResolver, uri) }
        ) { saida ->
            mp3.inputStream().use { entrada -> copiarEmBlocos(entrada, saida, verificarCancelamento) }
        }
    }

    /**
     * Exporta vários arquivos de texto (ex.: um por capítulo) dentro de uma subpasta nova
     * criada em [pastaSafUri]. Retorna quantos arquivos foram gravados com sucesso.
     */
    suspend fun exportarTextos(
        nomeSubpasta: String,
        arquivos: List<Pair<String, String>>,
        pastaSafUri: Uri
    ): Result<Int> = withContext(Dispatchers.IO) {
        val contextoCorrotina = coroutineContext
        val verificarCancelamento = { contextoCorrotina.ensureActive() }
        runCatching {
            val pastaDestino = criarSubpastaSaf(pastaSafUri, nomeSubpasta)
                ?: throw IOException(context.getString(R.string.export_falha_criar_pasta, nomeSubpasta))
            val porta = object : PortaSaf {
                override fun criarDocumento(pastaUri: Uri, mimeType: String, nome: String): Uri? =
                    DocumentsContract.createDocument(contentResolver, pastaUri, mimeType, nome)

                override fun abrirSaida(uri: Uri): OutputStream? = contentResolver.openOutputStream(uri)

                override fun removerDocumento(uri: Uri): Boolean =
                    DocumentsContract.deleteDocument(contentResolver, uri)
            }
            val lote = exportarTextosViaPorta(porta, pastaDestino, arquivos, verificarCancelamento)
            if (lote.falhas > 0) {
                val base = context.getString(R.string.export_falha_capitulos, lote.falhas, lote.total)
                val detalhe = if (lote.limpezasRecusadas > 0) {
                    "$base ${context.getString(R.string.export_falha_limpeza_parcial)}"
                } else {
                    base
                }
                throw IOException(detalhe)
            }
            lote.gravados
        }.onFailure { erro ->
            if (erro is CancellationException) throw erro
        }
    }

    private fun criarSubpastaSaf(pastaUri: Uri, nomePasta: String): Uri? {
        val parentDocUri =
            DocumentsContract.buildDocumentUriUsingTree(pastaUri, DocumentsContract.getTreeDocumentId(pastaUri))
        return DocumentsContract.createDocument(
            contentResolver, parentDocUri, DocumentsContract.Document.MIME_TYPE_DIR, nomePasta
        )
    }
}
