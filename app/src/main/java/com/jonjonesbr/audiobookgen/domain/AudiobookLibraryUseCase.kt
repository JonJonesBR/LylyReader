package com.jonjonesbr.audiobookgen.domain

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import androidx.annotation.RequiresApi
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore
import com.jonjonesbr.audiobookgen.ui.AudiobookItem
import com.jonjonesbr.audiobookgen.ui.CacheDeCapas
import com.jonjonesbr.audiobookgen.ui.configPreferidaParaCapa
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Listagem de audiobooks convertidos (pasta SAF configurada ou MediaStore/legacy scan) —
 * extraído de [com.jonjonesbr.audiobookgen.ui.LibraryActivity] pra ser reusável a partir de
 * um Service (Android Auto), não só de uma Activity.
 */
object AudiobookLibraryUseCase {
    private const val TAG = "AudiobookLibraryUseCase"
    private const val MS_POR_SEGUNDO = 1000L
    private const val LIMITE_METADADOS = 256
    private val metadados = LruCache<ChaveAudio, MetadadosAudio>(LIMITE_METADADOS)

    private data class ChaveAudio(val caminho: String, val tamanho: Long, val revisao: Long)

    suspend fun listar(context: Context): List<AudiobookItem> = withContext(Dispatchers.IO) {
        val tmp = mutableListOf<AudiobookItem>()
        val pastaStr = AppPrefs(context).pastaDestino
        if (pastaStr != null) {
            val uri = Uri.parse(pastaStr)
            val perms = context.contentResolver.persistedUriPermissions
            if (perms.any { it.uri == uri && it.isReadPermission }) {
                carregarDoPastaSaf(context, uri, tmp)
            } else {
                carregarDoDestinoPadrao(context, tmp)
            }
        } else {
            carregarDoDestinoPadrao(context, tmp)
        }
        tmp
    }

    private fun carregarDoDestinoPadrao(context: Context, dest: MutableList<AudiobookItem>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            carregarDoMediaStore(context, dest)
        } else {
            carregarDoPastaLegacy(context, dest)
        }
    }

    // query()/getColumnIndexOrThrow() lançam tipos heterogêneos (SecurityException,
    // IllegalArgumentException) — best-effort, mesmo padrão já aceito no projeto (T1.5).
    //
    // Usa a coleção MediaStore.Audio (não MediaStore.Downloads): confirmado em teste real de
    // dispositivo (Android 16) que a coleção Downloads esconde arquivos de outros donos (ou
    // órfãos, OWNER_PACKAGE_NAME nulo após reinstalação) mesmo com READ_MEDIA_AUDIO concedido —
    // é uma particularidade do MediaProvider, não um filtro desta query. READ_MEDIA_AUDIO
    // garante visibilidade irrestrita só na coleção Audio, onde o mesmo arquivo .mp3 também é
    // indexado.
    // DATA (caminho no disco) é deprecado, mas ainda vem preenchido; sem ele o cartão não casa com o player
    // quando este recebe o caminho do arquivo (P2). Opcional: se o sistema não informar, fica nulo.
    @Suppress("TooGenericExceptionCaught", "DEPRECATION")
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun carregarDoMediaStore(context: Context, dest: MutableList<AudiobookItem>) {
        val colunaRevisao = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.MediaColumns.GENERATION_MODIFIED
        } else {
            MediaStore.MediaColumns.DATE_MODIFIED
        }
        val projection = projecaoMediaStore(colunaRevisao)
        // MIME_TYPE aceita audio/mpeg E audio/x-wav|audio/wav: sem FFmpeg no device (nenhum
        // Android real tem o binário em PATH), o fallback Python puro salva WAV (Kokoro/
        // Supertonic sintetizam WAV) com extensão .mp3 — o MediaStore indexa pelo conteúdo
        // real (sniff), não pela extensão, então esses itens ficavam INVISÍVEIS aqui mesmo
        // tocando normalmente (MediaPlayer lê pelos magic bytes). Confirmado em teste real
        // de device (Android 16): arquivo gerado pelo Kokoro indexado como audio/x-wav.
        val selection = "${MediaStore.Audio.Media.MIME_TYPE} IN (?, ?, ?, ?) AND " +
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(
            MIME_MP3, "audio/x-wav", "audio/wav", MIME_M4A, "${Environment.DIRECTORY_DOWNLOADS}/"
        )

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol   = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val revisaoCol = cursor.getColumnIndex(colunaRevisao)

                while (cursor.moveToNext()) {
                    val id      = cursor.getLong(idCol)
                    val nome    = cursor.getString(nameCol)?.takeUnless { it.startsWith(".") } ?: continue
                    val tamanho = cursor.getLong(sizeCol)
                    val data    = cursor.getLong(dateCol) * MS_POR_SEGUNDO
                    val uri     = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val revisao = if (revisaoCol >= 0) cursor.getLong(revisaoCol) else 0L
                    val meta = metadadosDoArquivo(context, uri, null, tamanho, revisao)
                    val noDisco = if (dataCol >= 0) cursor.getString(dataCol) else null

                    dest.add(AudiobookItem(
                        nome          = NomeDoAudiobook.paraMostrar(meta.titulo, meta.autor, nome, meta.compositor),
                        nomeArquivo   = nome,
                        uri           = uri,
                        caminho       = null,
                        tamanhoBytes  = tamanho,
                        dataAdicionado = data,
                        duracaoMs     = meta.duracaoMs,
                        localizacao   = context.getString(R.string.folder_downloads),
                        progressoPct  = PlaybackProgressStore.percent(context, uri.toString()),
                        titulo        = NomeDoAudiobook.tituloDaEtiqueta(meta.titulo, meta.autor, meta.compositor),
                        autor         = NomeDoAudiobook.autorDaEtiqueta(meta.autor),
                        caminhoNoDisco = noDisco
                    ))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao consultar MediaStore: ${e.message}")
        }
    }

    private fun projecaoMediaStore(colunaRevisao: String) = arrayOf(
        colunaRevisao,
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.DATA,
    )

    private fun carregarDoPastaLegacy(context: Context, dest: MutableList<AudiobookItem>) {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.listFiles { f -> !f.name.startsWith(".") && f.extension.lowercase() == "mp3" }?.forEach { file ->
            val tamanho = file.length()
            val data = file.lastModified()
            val meta = metadadosDoArquivo(context, null, file.absolutePath, tamanho, data)
            val fileUri = Uri.fromFile(file)
            dest.add(AudiobookItem(
                nome           = NomeDoAudiobook.paraMostrar(meta.titulo, meta.autor, file.name, meta.compositor),
                nomeArquivo    = file.name,
                uri            = fileUri,
                caminho        = file.absolutePath,
                tamanhoBytes   = tamanho,
                dataAdicionado = data,
                duracaoMs      = meta.duracaoMs,
                localizacao    = context.getString(R.string.folder_downloads),
                progressoPct   = PlaybackProgressStore.percent(context, fileUri.toString()),
                titulo         = NomeDoAudiobook.tituloDaEtiqueta(meta.titulo, meta.autor, meta.compositor),
                autor          = NomeDoAudiobook.autorDaEtiqueta(meta.autor)
            ))
        }
    }

    // query()/getColumnIndexOrThrow() lançam tipos heterogêneos (SecurityException,
    // IllegalArgumentException) — best-effort, mesmo padrão já aceito no projeto (T1.5).
    @Suppress("TooGenericExceptionCaught")
    private fun carregarDoPastaSaf(context: Context, folderUri: Uri, dest: MutableList<AudiobookItem>) {
        try {
            val treeId      = DocumentsContract.getTreeDocumentId(folderUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folderUri, treeId)
            val projection  = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val nomePasta = resolverNomePastaSaf(context, folderUri)

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val colunas = ColunasSaf(
                    idCol   = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                    nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE),
                    dateCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                    mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                )
                while (cursor.moveToNext()) {
                    val item = itemDeCursorSaf(context, cursor, colunas, folderUri, nomePasta) ?: continue
                    dest.add(item)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao listar pasta SAF: ${e.message}")
        }
    }

    private data class ColunasSaf(
        val idCol: Int,
        val nameCol: Int,
        val sizeCol: Int,
        val dateCol: Int,
        val mimeCol: Int
    )

    /** Monta um [AudiobookItem] a partir da linha atual do cursor SAF, ou null se não for um MP3 válido. */
    private fun itemDeCursorSaf(
        context: Context,
        cursor: android.database.Cursor,
        colunas: ColunasSaf,
        folderUri: Uri,
        nomePasta: String
    ): AudiobookItem? {
        val mime = cursor.getString(colunas.mimeCol)
        val docId = cursor.getString(colunas.idCol)
        val nome = cursor.getString(colunas.nameCol)
        // AAC comprimido (MP4) também é audiolivro: sai como audio/mp4 com extensão .m4a.
        val formatoNaoAceito = mime != MIME_MP3 && mime != MIME_M4A
        val nomeInvalido = nome == null || nome.startsWith(".")
        if (formatoNaoAceito || docId == null || nomeInvalido) return null

        val tamanho = cursor.getLong(colunas.sizeCol)
        val data = cursor.getLong(colunas.dateCol)
        val fileUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, docId)
        val meta = metadadosDoArquivo(context, fileUri, null, tamanho, data)

        return AudiobookItem(
            nome           = NomeDoAudiobook.paraMostrar(meta.titulo, meta.autor, nome, meta.compositor),
            nomeArquivo    = nome,
            uri            = fileUri,
            caminho        = null,
            tamanhoBytes   = tamanho,
            dataAdicionado = data,
            duracaoMs      = meta.duracaoMs,
            localizacao    = nomePasta,
            progressoPct   = PlaybackProgressStore.percent(context, fileUri.toString()),
            titulo         = NomeDoAudiobook.tituloDaEtiqueta(meta.titulo, meta.autor, meta.compositor),
            autor          = NomeDoAudiobook.autorDaEtiqueta(meta.autor)
        )
    }

    /** A cada listagem o progresso é lido de novo. Só reutilize as etiquetas de arquivos sem alteração. */
    private fun metadadosDoArquivo(
        context: Context, uri: Uri?, caminho: String?, tamanho: Long, revisao: Long
    ): MetadadosAudio {
        if (tamanho <= 0 || revisao <= 0) return lerMetadados(context, uri, caminho)
        val chave = ChaveAudio(caminho ?: uri.toString(), tamanho, revisao)
        return metadados.get(chave) ?: lerMetadados(context, uri, caminho).also {
            // Arquivo incompleto ou falha transitória: tente novamente na próxima listagem.
            if (it.duracaoMs > 0) metadados.put(chave, it)
        }
    }

    /**
     * Duração e etiquetas (título, artista e compositor) lidas com um único MediaMetadataRetriever;
     * zeros/nulos se não abrir.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun lerMetadados(context: Context, uri: Uri?, caminho: String?): MetadadosAudio {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri != null) retriever.setDataSource(context, uri)
            else if (caminho != null) retriever.setDataSource(caminho)
            else return MetadadosAudio(0L, null, null, null)
            MetadadosAudio(
                duracaoMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                titulo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() },
                autor = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()?.takeIf { it.isNotEmpty() },
                compositor = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                    ?.trim()?.takeIf { it.isNotEmpty() }
            )
        } catch (_: Exception) {
            MetadadosAudio(0L, null, null, null)
        } finally {
            retriever.release()
        }
    }

    /**
     * Capa embutida no arquivo (quadro APIC), reduzida para cerca de [ladoPx] e lida fora da thread principal.
     * [CapaEmbutida.Ausente] só quando o arquivo abriu e não tem capa; se não abrir, [CapaEmbutida.Falha].
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun lerCapaEmbutida(context: Context, uri: Uri, ladoPx: Int): CapaEmbutida =
        withContext(CacheDeCapas.leituraLocal) {
            val retriever = MediaMetadataRetriever()
            try {
                val abriu = runCatching { retriever.setDataSource(context, uri) }.isSuccess
                if (!abriu) return@withContext CapaEmbutida.Falha
                val bytes = retriever.embeddedPicture ?: return@withContext CapaEmbutida.Ausente
                val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
                var amostra = 1
                val menorLado = minOf(limites.outWidth, limites.outHeight)
                while (menorLado / (amostra * 2) >= ladoPx) {
                    amostra *= 2
                }
                val opcoes = BitmapFactory.Options().apply {
                    inSampleSize = amostra
                    inPreferredConfig = configPreferidaParaCapa(limites.outMimeType)
                }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opcoes)
                if (bitmap != null) CapaEmbutida.Encontrada(bitmap) else CapaEmbutida.Ausente
            } catch (_: Exception) {
                CapaEmbutida.Falha
            } finally {
                retriever.release()
            }
        }

    /**
     * Lido de uma vez do arquivo: [titulo], [autor] e [compositor] são as etiquetas, sem vazio (null se não houver).
     * O [compositor] (TCOM) traz o marcador do app em MP3 gerados a partir da versão com autor real.
     */
    private data class MetadadosAudio(
        val duracaoMs: Long,
        val titulo: String?,
        val autor: String?,
        val compositor: String?
    )
}

/** Resultado de [AudiobookLibraryUseCase.lerCapaEmbutida]: a capa, arquivo sem capa, ou falha ao abrir. */
sealed class CapaEmbutida {
    class Encontrada(val bitmap: Bitmap) : CapaEmbutida()

    /** O arquivo abriu e não tem capa: a lista não pede de novo (a chave do item muda se o arquivo mudar). */
    object Ausente : CapaEmbutida()

    /** O arquivo não abriu (ainda sendo gravado, por exemplo): a lista tenta de novo numa próxima exibição. */
    object Falha : CapaEmbutida()
}
