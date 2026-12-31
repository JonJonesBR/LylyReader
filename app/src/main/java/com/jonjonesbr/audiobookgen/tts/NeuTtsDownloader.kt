package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

private const val BUFFER_BYTES = 16 * 1024
private const val TIMEOUT_CONEXAO_MS = 20_000
private const val TIMEOUT_LEITURA_MS = 60_000
private const val HTTP_MOVED_PERM = 301
private const val HTTP_FOUND = 302
private const val HTTP_SEE_OTHER = 303
private const val HTTP_TEMP_REDIRECT = 307
private const val HTTP_PERM_REDIRECT = 308
private const val MAX_REDIRECIONAMENTOS = 5
private val CODIGOS_REDIRECIONAMENTO = setOf(
    HTTP_MOVED_PERM, HTTP_FOUND, HTTP_SEE_OTHER, HTTP_TEMP_REDIRECT, HTTP_PERM_REDIRECT,
)

/**
 * Transporte HTTP autenticado no Hugging Face (com remoção do token em redirecionamentos para CDN)
 * e utilitários de validação/importação dos arquivos GGUF do NeuTTS Mini 1.
 */
internal object NeuTtsDownloader {
    private const val TAG = "NeuTtsDownloader"
    private const val SUFIXO_PARCIAL = ".part"
    private const val MIN_BYTES_GGUF = 1_000_000L
    private const val HTTP_OK = 200
    private const val HTTP_PARTIAL = 206
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_RANGE_NOT_SATISFIABLE = 416
    private const val MAGIC_GGUF = "GGUF"
    private const val TAMANHO_SHA256_HEX = 64

    fun arquivoGgufValido(arquivo: File): Boolean =
        arquivo.isFile && arquivo.length() >= MIN_BYTES_GGUF && validarCabecalhoGguf(arquivo)

    fun validarCabecalhoGguf(arquivo: File): Boolean {
        if (!arquivo.isFile || arquivo.length() < MAGIC_GGUF.length) return false
        val cabecalho = ByteArray(MAGIC_GGUF.length)
        val lidos = arquivo.inputStream().use { it.read(cabecalho) }
        return lidos == MAGIC_GGUF.length && String(cabecalho, Charsets.US_ASCII) == MAGIC_GGUF
    }

    fun tamanhoParcial(destino: File): Long =
        File(destino.parentFile, destino.name + SUFIXO_PARCIAL).let { if (it.isFile) it.length() else 0L }

    fun parseSha256Sums(conteudo: String): Map<String, String> {
        val mapa = linkedMapOf<String, String>()
        for (linha in conteudo.lineSequence()) {
            val limpa = linha.trim()
            if (limpa.isEmpty() || limpa.startsWith("#")) continue
            val partes = limpa.split(Regex("\\s+"), limit = 2)
            val hash = if (partes.size == 2) partes[0].lowercase() else ""
            val hexValido = hash.length == TAMANHO_SHA256_HEX && hash.all { it in '0'..'9' || it in 'a'..'f' }
            val nome = if (hexValido) partes[1].removePrefix("*").substringAfterLast('/') else ""
            if (nome.isNotEmpty()) mapa[nome] = hash
        }
        return mapa
    }

    fun mapearErroHttpHf(codigo: Int): NeuTtsModelManager.ErroAcessoHuggingFace? = when (codigo) {
        HTTP_UNAUTHORIZED -> NeuTtsModelManager.ErroAcessoHuggingFace(
            NeuTtsModelManager.TipoErroHf.TOKEN_INVALIDO,
            "Token do Hugging Face inválido ou expirado. Confira seu token de leitura no diálogo do NeuTTS."
        )
        HTTP_FORBIDDEN -> NeuTtsModelManager.ErroAcessoHuggingFace(
            NeuTtsModelManager.TipoErroHf.TERMOS_NAO_ACEITOS,
            "Acesso negado ao NeuTTS Mini 1. Aceite os termos em huggingface.co/neuphonic/neutts-mini-1 " +
                "com a mesma conta do token."
        )
        else -> null
    }

    fun exigirTokenHf(ctx: Context): String {
        val token = SecurePreferences.getNeuTtsHfToken(ctx).trim()
        if (token.isEmpty()) {
            throw NeuTtsModelManager.ErroAcessoHuggingFace(
                NeuTtsModelManager.TipoErroHf.SEM_TOKEN,
                "Informe seu token de leitura do Hugging Face (ou importe os arquivos GGUF locais) " +
                    "para usar o NeuTTS Mini 1."
            )
        }
        return token
    }

    fun validarGgufBaixado(destino: File, shaEsperado: String?) {
        val valido = arquivoGgufValido(destino) && (shaEsperado == null || sha256Hex(destino) == shaEsperado)
        if (!valido) {
            Log.e(TAG, "Arquivo NeuTTS inválido ou corrompido: ${destino.name} (bytes=${destino.length()})")
            destino.delete()
            throw IOException("O arquivo ${destino.name} chegou corrompido. Tente baixar de novo.")
        }
    }

    @Suppress("ThrowsCount")
    fun baixarComTokenERetomada(
        urlInicial: String,
        destino: File,
        token: String,
        onBytes: (Int) -> Unit,
    ) {
        destino.parentFile?.mkdirs()
        val parcial = File(destino.parentFile, destino.name + SUFIXO_PARCIAL)
        var offset = if (parcial.isFile) parcial.length() else 0L
        var conn = abrirConexaoComToken(urlInicial, token, offset)
        try {
            if (conn.responseCode == HTTP_RANGE_NOT_SATISFIABLE) {
                conn.disconnect()
                parcial.delete()
                offset = 0L
                conn = abrirConexaoComToken(urlInicial, token, 0L)
            }
            val code = conn.responseCode
            mapearErroHttpHf(code)?.let { throw it }
            if (code != HTTP_OK && code != HTTP_PARTIAL) {
                throw IOException("Erro HTTP $code ao baixar ${destino.name}")
            }
            gravarResposta(conn, parcial, retomar = code == HTTP_PARTIAL && offset > 0L, offset = offset, onBytes)
        } finally {
            conn.disconnect()
        }
        if (destino.exists()) destino.delete()
        if (!parcial.renameTo(destino)) throw IOException("Não foi possível finalizar ${destino.name}")
    }

    fun nomeDeUri(ctx: Context, uri: Uri): String {
        val nomeCursor = ctx.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val idx = if (cursor.moveToFirst()) cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME) else -1
                if (idx >= 0) cursor.getString(idx) else null
            }
        return nomeCursor?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    fun copiarPastaAssets(ctx: Context, caminhoAsset: String, destino: File) {
        val filhos = ctx.assets.list(caminhoAsset).orEmpty()
        if (filhos.isEmpty()) {
            ctx.assets.open(caminhoAsset).use { entrada ->
                FileOutputStream(destino).use { saida -> entrada.copyTo(saida, BUFFER_BYTES) }
            }
        } else {
            destino.mkdirs()
            for (filho in filhos) {
                copiarPastaAssets(ctx, "$caminhoAsset/$filho", File(destino, filho))
            }
        }
    }
}

private fun gravarResposta(
    conn: HttpURLConnection,
    parcial: File,
    retomar: Boolean,
    offset: Long,
    onBytes: (Int) -> Unit,
) {
    RandomAccessFile(parcial, "rw").use { raf ->
        if (retomar) raf.seek(offset) else raf.setLength(0L)
        conn.inputStream.use { entrada -> copiarStreamParaRaf(entrada, raf, onBytes) }
    }
}

private fun copiarStreamParaRaf(entrada: InputStream, raf: RandomAccessFile, onBytes: (Int) -> Unit) {
    val buf = ByteArray(BUFFER_BYTES)
    while (true) {
        val n = entrada.read(buf)
        if (n <= 0) break
        raf.write(buf, 0, n)
        onBytes(n)
    }
}

/**
 * Só envia o token ao Hugging Face, e só por https: o domínio exato ou um subdomínio dele
 * (não casa "evilhuggingface.co"). URLs pré-assinadas do CDN ficam sem token.
 */
internal fun deveEnviarTokenHf(url: URL): Boolean {
    val host = url.host.lowercase()
    return url.protocol == "https" && (host == "huggingface.co" || host.endsWith(".huggingface.co"))
}

/** Recusa qualquer passo do download que não seja https (inclusive a URL inicial e cada redirecionamento). */
internal fun exigirHttps(url: URL) {
    if (url.protocol != "https") throw IOException("Download do NeuTTS recusado: só https é aceito.")
}

private fun abrirConexaoComToken(urlInicial: String, token: String, offset: Long): HttpURLConnection {
    var atual = urlInicial
    repeat(MAX_REDIRECIONAMENTOS + 1) {
        val url = URL(atual)
        exigirHttps(url)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_CONEXAO_MS
            readTimeout = TIMEOUT_LEITURA_MS
            if (deveEnviarTokenHf(url)) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
        }
        if (conn.responseCode in CODIGOS_REDIRECIONAMENTO) {
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (loc.isNullOrBlank()) throw IOException("Redirecionamento sem destino ao baixar NeuTTS.")
            atual = URL(url, loc).toString()
        } else {
            return conn
        }
    }
    throw IOException("Redirecionamentos demais ao baixar NeuTTS.")
}
