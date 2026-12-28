package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.domain.LivroEncontrado
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import java.io.File
import java.io.IOException

/** Guarda só o texto. Os originais ilustrados podem ultrapassar o limite de 50 MB da biblioteca. */
internal object PdfWikisource {
    class SemTexto : IOException()

    suspend fun baixar(ctx: Context, livro: LivroEncontrado, destino: File, progresso: (Long) -> Unit): File {
        if (destino.isFile && destino.length() > 0L) return destino
        var anterior = 0L
        val pdf = LinkDownloader.baixar(ctx, livro.urlEpub) { lidos, _ ->
            progresso(lidos - anterior)
            anterior = lidos
        }.arquivo
        try {
            if (pdf.length() != livro.bytesPdf) throw IOException("Digitalização incompleta")
            extrair(ctx, pdf, destino)
            return destino
        } finally {
            pdf.delete()
        }
    }

    private suspend fun extrair(ctx: Context, pdf: File, destino: File) {
        val contexto = currentCoroutineContext()
        val parcial = File.createTempFile("texto_", ".part", destino.parentFile)
        try {
            PythonInicio.garantir(ctx)
            val ok = Python.getInstance().getModule("pdf_extract")
                .callAttr("salvar_texto_wikisource", pdf.path, parcial.path, contexto.job).toBoolean()
            contexto.ensureActive()
            if (!ok) throw SemTexto()
            if (!parcial.renameTo(destino)) throw IOException("Não foi possível salvar o texto")
        } finally {
            parcial.delete()
        }
    }
}
