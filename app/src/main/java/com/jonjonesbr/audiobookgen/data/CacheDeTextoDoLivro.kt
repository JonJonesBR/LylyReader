package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.IMPRESSAO_DAS_REGRAS_DE_TEXTO
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.TextoExtraidoJson
import com.jonjonesbr.audiobookgen.util.LanguageDetector.TAMANHO_AMOSTRA
import java.io.File
import java.security.MessageDigest

/**
 * Texto do livro já extraído (e já limpo para a narração) guardado no aparelho: abrir de novo o mesmo livro
 * não precisa do Python, e o leitor aparece quase na hora. A chave leva o arquivo (caminho, tamanho, data),
 * as regras de extração e limpeza ([IMPRESSAO_DAS_REGRAS_DE_TEXTO]: atualizar o app sem mexer nelas mantém os
 * textos) e, no texto limpo, o formato, o idioma e as palavras excluídas. Guarda os [MAX_ARQUIVOS] textos (bruto e
 * limpo contam um cada) usados mais recentemente.
 */
object CacheDeTextoDoLivro {
    private const val TAG = "CacheDeTextoDoLivro"
    private const val PASTA = "texto_livros"
    private const val MAX_ARQUIVOS = 40

    /** Temporário de gravação mais velho que isso é resto de uma gravação interrompida: pode apagar. */
    internal const val IDADE_MAXIMA_TEMPORARIO_MS = 60L * 60L * 1000L

    /** Null quando o arquivo não existe (nada a guardar nem a ler). */
    fun chaveBruto(caminho: String): String? {
        val arquivo = File(caminho)
        if (!arquivo.isFile) return null
        return "bruto|$caminho|${arquivo.length()}|${arquivo.lastModified()}|$IMPRESSAO_DAS_REGRAS_DE_TEXTO"
    }

    fun chaveLimpo(chaveBruto: String, formato: String, idioma: String, blacklist: List<String>): String =
        "limpo|$chaveBruto|$formato|$idioma|${blacklist.joinToString("\u0001")}"

    /** O preparo em segundo plano só precisa saber se há cache. O leitor verifica o conteúdo ao abrir. */
    internal fun existe(context: Context, chave: String): Boolean = arquivoDa(context, chave).isFile

    fun ler(context: Context, chave: String?): TextoExtraido? = lerComRemovidas(context, chave)?.first

    /** Texto limpo e quantas linhas a limpeza removeu. */
    @Suppress("TooGenericExceptionCaught") // cache estragado nunca pode impedir a abertura do livro
    fun lerComRemovidas(context: Context, chave: String?, bruto: TextoExtraido? = null): Pair<TextoExtraido, Int>? {
        val arquivo = chave?.let { arquivoDa(context, it) }?.takeIf { it.isFile } ?: return null
        return try {
            val lido = arquivo.lerTextoCompacto { TextoExtraidoJson.doCacheComRemovidas(it, bruto) }
            arquivo.setLastModified(System.currentTimeMillis()) // usado agora: fica entre os mais recentes
            lido
        } catch (e: Exception) {
            Log.w(TAG, "Cache de texto ilegível, descartado", e)
            arquivo.delete()
            null
        }
    }

    fun gravar(context: Context, chave: String?, texto: TextoExtraido, removidas: Int = 0) {
        publicar(context, chave) { arquivo ->
            arquivo.gravarTextoCompacto(texto.totalChars) { TextoExtraidoJson.paraCache(it, texto, removidas) }
        }
    }

    fun gravarLimpeza(context: Context, chave: String?, alteracoes: String) {
        publicar(context, chave) { arquivo ->
            arquivo.gravarTextoCompacto(alteracoes.length) { it.write(alteracoes) }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun publicar(context: Context, chave: String?, escrever: (File) -> Unit) {
        val destino = arquivoDa(context, chave ?: return)
        try {
            destino.parentFile?.mkdirs()
            val temporario = File.createTempFile(destino.name, ".tmp", destino.parentFile)
            var publicado = false
            try {
                escrever(temporario)
                publicado = temporario.renameTo(destino)
            } finally {
                if (!publicado) temporario.delete()
            }
            if (publicado) destino.parentFile?.limitarCacheDeTexto(MAX_ARQUIVOS)
        } catch (e: Exception) {
            Log.w(TAG, "Não foi possível guardar o texto do livro", e)
        }
    }

    /** Lê apenas os primeiros parágrafos do cache bruto para identificar o idioma. */
    fun amostraBruta(context: Context, caminho: String): String? {
        val arquivo = chaveBruto(caminho)?.let { arquivoDa(context, it) }
        if (arquivo == null || !arquivo.isFile) return null
        return runCatching {
            arquivo.lerTextoCompacto { entrada ->
                val leitor = android.util.JsonReader(entrada)
                val amostra = StringBuilder()
                leitor.beginObject()
                while (leitor.hasNext() && amostra.length < TAMANHO_AMOSTRA) {
                    if (leitor.nextName() != "p") {
                        leitor.skipValue()
                    } else {
                        leitor.beginArray()
                        while (leitor.hasNext() && amostra.length < TAMANHO_AMOSTRA) {
                            leitor.beginArray()
                            if (leitor.hasNext()) {
                                amostra.append(leitor.nextString().take(TAMANHO_AMOSTRA - amostra.length)).append(' ')
                            }
                            while (leitor.hasNext()) leitor.skipValue()
                            leitor.endArray()
                        }
                        break
                    }
                }
                amostra.toString().take(TAMANHO_AMOSTRA)
            }
        }.getOrNull()
    }

    /** Bytes ocupados pela pasta inteira, temporários incluídos. Pasta ausente conta como zero. */
    fun tamanhoBytes(context: Context): Long =
        pastaDoCache(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Apaga todos os textos guardados (são refeitos na próxima abertura do livro). Nunca lança. */
    fun limpar(context: Context) {
        runCatching { pastaDoCache(context).deleteRecursively() }
            .onFailure { Log.w(TAG, "Não foi possível apagar o texto guardado dos livros", it) }
    }

    private fun pastaDoCache(context: Context): File = File(context.cacheDir, PASTA)

    @OptIn(ExperimentalStdlibApi::class)
    private fun arquivoDa(context: Context, chave: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(chave.toByteArray(Charsets.UTF_8))
            .toHexString()
        return File(pastaDoCache(context), "$hash.json")
    }
}

/**
 * Limita a pasta aos [limite] textos mais recentes e apaga temporários abandonados (mais velhos que
 * [CacheDeTextoDoLivro.IDADE_MAXIMA_TEMPORARIO_MS]). Temporário recente pode ser gravação em andamento: fica.
 */
private fun File.limitarCacheDeTexto(limite: Int, agora: Long = System.currentTimeMillis()) {
    val idadeMaxima = CacheDeTextoDoLivro.IDADE_MAXIMA_TEMPORARIO_MS
    listFiles { f -> f.name.endsWith(".tmp") && agora - f.lastModified() > idadeMaxima }?.forEach { it.delete() }
    val arquivos = listFiles { f -> f.name.endsWith(".json") } ?: return
    if (arquivos.size > limite) {
        arquivos.map { it to it.lastModified() }.sortedByDescending { it.second }
            .drop(limite).forEach { it.first.delete() }
    }
}
