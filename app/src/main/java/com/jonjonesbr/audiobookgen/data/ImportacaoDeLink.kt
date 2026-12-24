package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.domain.LinkDeArtigo
import com.jonjonesbr.audiobookgen.domain.LinkException
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.MotivoLink
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.util.PythonInicio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Do link à biblioteca: um arquivo de livro entra como está; de uma página da web entra só o texto do artigo. */
object ImportacaoDeLink {
    private const val IDADE_DA_SOBRA_MS = 60 * 60 * 1000L

    /** Trocas para teste (na JVM não há rede nem Python). */
    @Volatile
    internal var baixar: suspend (Context, String) -> LinkDownloader.Baixado = { ctx, url ->
        LinkDownloader.baixar(ctx, url) { _, _ -> }
    }

    /** Grava o artigo da página (1º arquivo) no 2º e devolve o título; null quando a página não tem texto para ler. */
    @Volatile
    internal var extrairArtigo: (Context, File, File, String?) -> String? = { ctx, pagina, destino, charset ->
        PythonInicio.garantir(ctx)
        Python.getInstance().getModule("artigo_web")
            .callAttr("extrair_artigo", pagina.absolutePath, destino.absolutePath, charset)?.toString()
    }

    /** Lança [LinkException] com o motivo quando o link não vira livro. */
    suspend fun importar(ctx: Context, url: String): LivroBiblioteca {
        apagarSobras(ctx)
        val baixado = baixar(ctx, url)
        return try {
            val pagina = baixado.pagina
            if (pagina == null) {
                BibliotecaStore.importarArquivo(ctx, baixado.arquivo, baixado.nome, OrigemLivro.ARQUIVO, null)
            } else {
                importarArtigo(ctx, baixado.arquivo, pagina)
            }
        } finally {
            baixado.arquivo.delete()
        }
    }

    /** Tela girada ou fechada no instante em que o download termina: ninguém recebe o arquivo para apagar. */
    private suspend fun apagarSobras(ctx: Context) = withContext(Dispatchers.IO) {
        val limite = System.currentTimeMillis() - IDADE_DA_SOBRA_MS
        ctx.cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith(LinkDownloader.PREFIXO_TEMPORARIO) && it.lastModified() < limite }
            .forEach { it.delete() }
    }

    private suspend fun importarArtigo(ctx: Context, arquivo: File, pagina: LinkDownloader.Pagina): LivroBiblioteca =
        withContext(Dispatchers.IO) {
            val artigo = File.createTempFile("artigo_", ".html", ctx.cacheDir)
            try {
                val titulo = extrairArtigo(ctx, arquivo, artigo, pagina.charset)
                    ?: throw LinkException(MotivoLink.SEM_ARTIGO)
                BibliotecaStore.importarArquivo(
                    ctx, artigo, LinkDeArtigo.nomeDoArquivo(titulo, pagina.url), OrigemLivro.ARQUIVO, null,
                    tituloPreferido = titulo
                )
            } finally {
                artigo.delete()
            }
        }
}
