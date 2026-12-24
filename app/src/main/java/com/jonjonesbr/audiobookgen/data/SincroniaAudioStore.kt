package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.jonjonesbr.audiobookgen.domain.TrechoAudio
import java.io.File
import java.security.MessageDigest

/**
 * Início de cada trecho do audiobook gerado (ver [TrechoAudio]), para o leitor destacar o trecho exato que está
 * tocando. Um arquivo por MP3 em `filesDir/sincronia_audio/`; pode ter milhares de trechos, por isso não fica em prefs.
 * Audiobooks gerados antes deste recurso não têm arquivo, e o destaque continua aproximado.
 */
object SincroniaAudioStore {
    private const val PASTA = "sincronia_audio"

    @OptIn(ExperimentalStdlibApi::class)
    private fun arquivo(ctx: Context, caminhoMp3: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(caminhoMp3.toByteArray())
            .toHexString()
        return File(File(ctx.filesDir, PASTA), "$hash.json")
    }

    fun salvarJson(ctx: Context, caminhoMp3: String, json: String?) {
        if (caminhoMp3.isBlank()) return
        val destino = arquivo(ctx, caminhoMp3)
        if (json.isNullOrBlank() || json == "[]") {
            destino.delete()
            return
        }
        runCatching {
            destino.parentFile?.mkdirs()
            val temporario = File.createTempFile(destino.name, ".tmp", destino.parentFile)
            try {
                temporario.gravarTextoCompacto(json.length) { it.write(json) }
                java.nio.file.Files.move(
                    temporario.toPath(), destino.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
            } finally {
                temporario.delete()
            }
        }
    }

    fun carregar(ctx: Context, caminhoMp3: String): List<TrechoAudio> {
        if (caminhoMp3.isBlank()) return emptyList()
        val origem = arquivo(ctx, caminhoMp3)
        return if (origem.isFile) {
            runCatching { origem.lerTextoCompacto { lerTrechos(it) } }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    fun remover(ctx: Context, caminhoMp3: String) {
        arquivo(ctx, caminhoMp3).delete()
    }
}

/** Lê as marcas do audiobook uma por vez. Campos desconhecidos não invalidam os demais trechos. */
internal fun lerTrechos(entrada: java.io.Reader): List<TrechoAudio> = JsonReader(entrada).use { json ->
    val trechos = ArrayList<TrechoAudio>()
    json.beginArray()
    while (json.hasNext()) {
        if (json.peek() != JsonToken.BEGIN_OBJECT) {
            json.skipValue()
            continue
        }
        var inicio = -1L
        var texto = ""
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "inicio_ms" -> inicio = json.valorSimples().toLongOrNull() ?: -1L
                "texto" -> texto = json.valorSimples()
                else -> json.skipValue()
            }
        }
        json.endObject()
        if (inicio >= 0 && texto.isNotBlank()) trechos.add(TrechoAudio(inicio, texto))
    }
    json.endArray()
    require(json.peek() == JsonToken.END_DOCUMENT)
    trechos
}

private fun JsonReader.valorSimples(): String = when (peek()) {
    JsonToken.STRING, JsonToken.NUMBER -> nextString()
    else -> {
        skipValue()
        ""
    }
}
