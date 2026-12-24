package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.TextoExtraidoJson
import com.jonjonesbr.audiobookgen.util.LanguageDetector.TAMANHO_AMOSTRA
import java.io.File
import java.security.MessageDigest

/**
 * Texto do livro já extraído (e já limpo para a narração) guardado no aparelho: abrir de novo o mesmo livro
 * não precisa do Python, e o leitor aparece quase na hora. A chave leva o arquivo (caminho, tamanho, data),
 * a instalação do app (regras novas de extração e limpeza invalidam tudo) e, no texto limpo, o formato, o idioma
 * e as palavras excluídas. Guarda os [MAX_ARQUIVOS] textos (bruto e limpo contam um cada) usados mais recentemente.
 */
object CacheDeTextoDoLivro {
    private const val TAG = "CacheDeTextoDoLivro"
    private const val PASTA = "texto_livros"
    private const val MAX_ARQUIVOS = 40

    /** Null quando o arquivo não existe (nada a guardar nem a ler). */
    fun chaveBruto(context: Context, caminho: String): String? {
        val arquivo = File(caminho)
        if (!arquivo.isFile) return null
        return "bruto|$caminho|${arquivo.length()}|${arquivo.lastModified()}|${versaoDoApp(context)}"
    }

    /** Muda a cada instalação ou atualização do app: regras novas de extração e limpeza valem na hora. */
    private fun versaoDoApp(context: Context): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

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
            if (publicado) podar(destino.parentFile)
        } catch (e: Exception) {
            Log.w(TAG, "Não foi possível guardar o texto do livro", e)
        }
    }

    /** Lê apenas os primeiros parágrafos do cache bruto para identificar o idioma. */
    fun amostraBruta(context: Context, caminho: String): String? {
        val arquivo = chaveBruto(context, caminho)?.let { arquivoDa(context, it) }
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

    private fun podar(pasta: File?) {
        val arquivos = pasta?.listFiles { f -> f.name.endsWith(".json") } ?: return
        if (arquivos.size > MAX_ARQUIVOS) {
            arquivos.map { it to it.lastModified() }.sortedByDescending { it.second }
                .drop(MAX_ARQUIVOS).forEach { it.first.delete() }
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun arquivoDa(context: Context, chave: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(chave.toByteArray(Charsets.UTF_8))
            .toHexString()
        return File(File(context.cacheDir, PASTA), "$hash.json")
    }
}
