package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resultado da verificação do audiobook vinculado a um livro, sem remover o vínculo em falha temporária. */
sealed interface EstadoAudioDoLivro {
    data class Disponivel(val caminho: String) : EstadoAudioDoLivro
    data object SemVinculo : EstadoAudioDoLivro
    data class Ausente(val caminho: String) : EstadoAudioDoLivro
    data class AcessoIndisponivel(val caminho: String) : EstadoAudioDoLivro

    fun caminhoDisponivel(): String? = (this as? Disponivel)?.caminho
}

/**
 * Resolve o audiobook vinculado a [livro] fora da thread principal.
 * Diferencia permissão perdida ou falha temporária ([EstadoAudioDoLivro.AcessoIndisponivel]) de
 * inexistência confirmada ([EstadoAudioDoLivro.Ausente]), e propaga [CancellationException].
 */
object ResolutorAudioDoLivro {

    suspend fun resolver(ctx: Context, livro: LivroBiblioteca): EstadoAudioDoLivro =
        withContext(Dispatchers.IO) {
            val mp3 = LinkedBookStore.mp3Vinculado(ctx, BibliotecaStore.arquivoDo(ctx, livro).absolutePath)
            resolverCaminho(
                mp3 = mp3,
                abrirDescritor = { uri -> ctx.contentResolver.openFileDescriptor(Uri.parse(uri), "r") },
                arquivoExiste = { caminho -> File(caminho).isFile },
            )
        }

    internal suspend fun resolverCaminho(
        mp3: String?,
        abrirDescritor: (String) -> ParcelFileDescriptor?,
        arquivoExiste: (String) -> Boolean,
    ): EstadoAudioDoLivro = withContext(Dispatchers.IO) {
        when {
            mp3.isNullOrBlank() -> EstadoAudioDoLivro.SemVinculo
            mp3.startsWith("content://") -> resolverUri(mp3, abrirDescritor)
            arquivoExiste(mp3) -> EstadoAudioDoLivro.Disponivel(mp3)
            else -> EstadoAudioDoLivro.Ausente(mp3)
        }
    }

    private fun resolverUri(
        uri: String,
        abrirDescritor: (String) -> ParcelFileDescriptor?,
    ): EstadoAudioDoLivro = try {
        val aberto = abrirDescritor(uri)?.use { true } ?: false
        if (aberto) EstadoAudioDoLivro.Disponivel(uri) else EstadoAudioDoLivro.Ausente(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (_: FileNotFoundException) {
        EstadoAudioDoLivro.Ausente(uri)
    } catch (_: SecurityException) {
        EstadoAudioDoLivro.AcessoIndisponivel(uri)
    } catch (_: IOException) {
        EstadoAudioDoLivro.AcessoIndisponivel(uri)
    } catch (_: IllegalArgumentException) {
        EstadoAudioDoLivro.AcessoIndisponivel(uri)
    }
}
