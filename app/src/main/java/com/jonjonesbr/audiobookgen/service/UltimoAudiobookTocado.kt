package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.Retomada
import com.jonjonesbr.audiobookgen.domain.UltimoAudiobook
import com.jonjonesbr.audiobookgen.domain.decidirRetomada
import com.jonjonesbr.audiobookgen.util.posicaoDeRetomada
import java.io.File

/** Item da sessão de mídia. Com [autor] conhecido, o painel (Android 13+) mostra o autor, não a etiqueta do MP3. */
internal fun itemDeAudiobook(caminho: String, nome: String, uri: Uri, autor: String?): MediaItem =
    MediaItem.Builder()
        .setUri(uri)
        .setMediaId(caminho)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(nome).setArtist(autor).setIsBrowsable(false).setIsPlayable(true).build()
        )
        .build()

/** Último audiolivro tocado, para a retomada pelo fone ou pelo painel do sistema com o app encerrado. */
class UltimoAudiobookTocado(
    private val context: Context,
    private val prefs: AppPrefs,
    private val permitido: (String) -> Boolean,
) {
    fun gravar(caminho: String, nome: String) {
        if (caminho.isNotBlank()) prefs.ultimoAudiobook = UltimoAudiobook(caminho, nome)
    }

    /**
     * O que retomar, ou null. O arquivo ausente não apaga o que está guardado: logo depois de ligar o aparelho, o
     * cartão de memória pode ainda não estar montado.
     */
    fun retomada(): Retomada? {
        val ultimo = prefs.ultimoAudiobook
        return decidirRetomada(
            ultimo = ultimo,
            existe = ultimo != null && existe(ultimo.caminho),
            permitido = ultimo != null && permitido(ultimo.caminho),
            posicaoMs = ultimo?.let { posicaoSalva(it.caminho) } ?: 0L,
        )
    }

    /** Se o audiolivro ainda está no aparelho: arquivo, ou URI do MediaStore/SAF que ainda abre. */
    private fun existe(caminho: String): Boolean {
        val uri = Uri.parse(caminho)
        return when (uri.scheme) {
            "content" ->
                runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } }.getOrNull() == true
            null -> File(caminho).isFile
            "file" -> uri.path?.let { File(it).isFile } == true
            else -> false
        }
    }

    /** Mesmo critério de início e fim da reprodução normal, sem o recuo (o serviço o aplica ao ficar pronto). */
    private fun posicaoSalva(caminho: String): Long {
        val salvo = PlaybackProgressStore.load(context, caminho)
        return posicaoDeRetomada(salvo?.positionMs, salvo?.durationMs ?: 0, 0).toLong()
    }
}
