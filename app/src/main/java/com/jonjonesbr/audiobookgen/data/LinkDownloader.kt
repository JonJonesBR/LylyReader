package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.LinkDeArtigo
import com.jonjonesbr.audiobookgen.domain.LinkDeLivro
import com.jonjonesbr.audiobookgen.domain.LinkException
import com.jonjonesbr.audiobookgen.domain.MotivoLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Baixa o arquivo ou a página de um link para o cache (Fase P-E). Segue redirecionamentos à mão (no máximo 6; nunca de
 * https para http), respeita os tetos de tamanho ([LinkDeLivro.MAX_BYTES], [LinkDeArtigo.MAX_BYTES]) e, fora páginas da
 * web, só aceita formatos de livro suportados.
 */
object LinkDownloader {
    private const val TIMEOUT_MS = 20_000
    private const val MAX_REDIRECIONAMENTOS = 6
    internal const val PREFIXO_TEMPORARIO = "link_"
    private const val NOME_DA_PAGINA = "pagina.html"
    private const val USER_AGENT = "LylyReader/1 (leitor de audiobooks)"

    /** [pagina] só vem quando o link abriu uma página da web, que ainda não é um livro. */
    class Baixado(val arquivo: File, val nome: String, val pagina: Pagina? = null)

    /** Endereço final (depois dos redirecionamentos) e charset informado pelo servidor. */
    class Pagina(val url: String, val charset: String?)

    suspend fun baixar(ctx: Context, url: String, aoProgredir: (bytes: Long, total: Long) -> Unit): Baixado =
        withContext(Dispatchers.IO) {
            var atual = URL(url)
            if (atual.protocol != "https") throw LinkException(MotivoLink.INSEGURO, "Só baixamos por https")
            var conn: HttpURLConnection? = null
            try {
                var tentativas = 0
                while (true) {
                    conn?.disconnect()
                    conn = (atual.openConnection() as HttpURLConnection).apply {
                        connectTimeout = TIMEOUT_MS
                        readTimeout = TIMEOUT_MS
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    val codigo = conn.responseCode
                    if (codigo in REDIRECIONAMENTOS) {
                        if (++tentativas > MAX_REDIRECIONAMENTOS) throw LinkException(MotivoLink.REDE, "Redirecionamentos demais")
                        val destino = conn.getHeaderField("Location") ?: throw LinkException(MotivoLink.REDE, "Redirecionamento sem destino")
                        val proximo = URL(atual, destino)
                        // Só https: um redirecionamento para http deixaria o livro ser adulterado no caminho.
                        if (proximo.protocol != "https") {
                            throw LinkException(MotivoLink.INSEGURO, "O link tentou sair de https")
                        }
                        atual = proximo
                        continue
                    }
                    if (codigo != HttpURLConnection.HTTP_OK) {
                        throw LinkException(LinkDeArtigo.motivoDaResposta(codigo), "O servidor respondeu $codigo")
                    }
                    break
                }
                val resposta = conn!!
                val tipo = resposta.contentType
                val pagina = paginaDe(atual.toString(), tipo)
                val limite = if (pagina == null) LinkDeLivro.MAX_BYTES else LinkDeArtigo.MAX_BYTES
                val grandeDemais = if (pagina == null) MotivoLink.GRANDE else MotivoLink.SEM_ARTIGO
                val total = resposta.contentLengthLong
                if (total > limite) throw LinkException(grandeDemais)
                val nome = if (pagina != null) NOME_DA_PAGINA else LinkDeLivro.nomeComExtensao(
                    LinkDeLivro.nomeDoArquivo(atual.toString(), resposta.getHeaderField("Content-Disposition")), tipo
                ) ?: throw LinkException(MotivoLink.FORMATO)
                val saida = File.createTempFile(PREFIXO_TEMPORARIO, ".tmp", ctx.cacheDir)
                try {
                    var lidos = 0L
                    resposta.inputStream.use { entrada ->
                        saida.outputStream().use { destino ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = entrada.read(buffer)
                                if (n < 0) break
                                lidos += n
                                if (lidos > limite) throw LinkException(grandeDemais)
                                destino.write(buffer, 0, n)
                                aoProgredir(lidos, total)
                            }
                        }
                    }
                    if (lidos == 0L) throw LinkException(MotivoLink.REDE, "Arquivo vazio")
                    Baixado(saida, nome, pagina)
                } catch (e: Throwable) {
                    saida.delete()
                    throw if (e is IOException) LinkException(MotivoLink.REDE, e.message) else e
                }
            } finally {
                conn?.disconnect()
            }
        }

    /** Null: o link trouxe um arquivo. Recusa página que não pode ser artigo (tela do Drive, `.epub` sem arquivo). */
    private fun paginaDe(url: String, tipo: String?): Pagina? {
        if (!LinkDeLivro.ehPaginaWeb(tipo)) return null
        if (!LinkDeArtigo.podeSerArtigo(url)) throw LinkException(MotivoLink.PAGINA_WEB)
        return Pagina(url, LinkDeArtigo.charsetDe(tipo))
    }

    private val REDIRECIONAMENTOS = setOf(
        HttpURLConnection.HTTP_MOVED_PERM, HttpURLConnection.HTTP_MOVED_TEMP, HttpURLConnection.HTTP_SEE_OTHER, 307, 308
    )
}
