package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Arquivos dos pacotes Tiny-Voca (`filesDir/tinyvoca/haple` e `filesDir/tinyvoca/semfence`).
 * Cada arquivo é conferido pelo `SHA256SUMS` baixado do pacote; o ONNX também tem o hash fixo no código.
 */
internal object TinyVocaModelManager {
    private const val TAG = "TinyVocaModelManager"
    private const val SUFIXO_PARCIAL = ".part"
    /** Mensagem de download corrompido no idioma do app; o nome do motor não se traduz. */
    private fun mensagemCorrompido(ctx: Context): String = ctx.getString(R.string.erro_vozes_corrompidas, "Tiny-Voca")

    fun dir(ctx: Context, pacote: TinyVocaVozes.Pacote): File = File(ctx.filesDir, pacote.subdir)

    fun arquivo(ctx: Context, pacote: TinyVocaVozes.Pacote, nome: String): File = File(dir(ctx, pacote), nome)

    fun modelo(ctx: Context, pacote: TinyVocaVozes.Pacote): File = arquivo(ctx, pacote, pacote.modelo)

    fun url(pacote: TinyVocaVozes.Pacote, nome: String): String = "${pacote.urlBase}/$nome"

    fun isReady(ctx: Context, pacoteId: String): Boolean {
        val pacote = TinyVocaVozes.pacote(pacoteId) ?: return false
        return pacote.arquivos.all { arquivo(ctx, pacote, it).let { f -> f.isFile && f.length() > 0L } }
    }

    fun tamanhoOcupado(ctx: Context, pacoteId: String? = null): Long {
        val alvo = if (pacoteId == null) TinyVocaVozes.pacotes else listOfNotNull(TinyVocaVozes.pacote(pacoteId))
        return alvo.sumOf { pacote ->
            val pasta = dir(ctx, pacote)
            if (pasta.exists()) pasta.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        }
    }

    /** Apaga a pasta do pacote (ou de todos, se [pacoteId] for nulo), inclusive `.part`. */
    fun delete(ctx: Context, pacoteId: String? = null) {
        val alvo = if (pacoteId == null) TinyVocaVozes.pacotes else listOfNotNull(TinyVocaVozes.pacote(pacoteId))
        alvo.forEach { dir(ctx, it).deleteRecursively() }
    }

    /**
     * Baixa os arquivos que faltam. O `SHA256SUMS` vem primeiro e vale para os demais; um arquivo que não
     * bate com ele (ou o ONNX que não bate com o hash fixo) é apagado e o download falha.
     */
    suspend fun download(ctx: Context, pacoteId: String, progresso: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val pacote = TinyVocaVozes.pacote(pacoteId)
                ?: throw IOException("Pacote Tiny-Voca desconhecido: $pacoteId")
            dir(ctx, pacote).mkdirs()
            val sums = TinyVocaVozes.ARQUIVO_SHA256SUMS
            val ordem = listOf(sums) + pacote.arquivos.filter { it != sums }
            var baixado = 0L
            val total = TinyVocaVozes.BYTES_POR_PACOTE
            progresso(0f)
            var somas: Map<String, String> = emptyMap()
            for (nome in ordem) {
                val destino = arquivo(ctx, pacote, nome)
                if (nome == TinyVocaVozes.ARQUIVO_SHA256SUMS) destino.delete()
                if (!(destino.isFile && destino.length() > 0L)) {
                    SupertonicAssetManager.downloadFileWithResume(url(pacote, nome), destino) { bytes ->
                        baixado += bytes
                        progresso((baixado.toFloat() / total).coerceIn(0f, LIMITE_ANTES_DE_CONCLUIR))
                    }
                }
                if (nome == TinyVocaVozes.ARQUIVO_SHA256SUMS) somas = lerSomas(destino)
                else conferir(ctx, pacote, destino, somas)
            }
            progresso(1f)
        }

    private fun lerSomas(arquivo: File): Map<String, String> = parseSha256Sums(arquivo.readText())

    private fun conferir(ctx: Context, pacote: TinyVocaVozes.Pacote, destino: File, somas: Map<String, String>) {
        val esperado = somas[destino.name]
        val obtido = sha256Hex(destino)
        val fixo = if (destino.name == pacote.modelo) pacote.sha256Modelo else null
        val confere = esperado != null && obtido == esperado
        val confereFixo = fixo == null || obtido == fixo
        if (!confere || !confereFixo) {
            Log.e(TAG, "Arquivo ${destino.name} não confere com o SHA256SUMS")
            destino.delete()
            File(destino.parentFile, destino.name + SUFIXO_PARCIAL).delete()
            throw IOException(mensagemCorrompido(ctx))
        }
    }

    private const val LIMITE_ANTES_DE_CONCLUIR = 0.99f
}

/** Lê um `SHA256SUMS` (`<hash>  <nome>`, com `*` ou `./` opcionais) e devolve nome para hash minúsculo. */
internal fun parseSha256Sums(texto: String): Map<String, String> =
    texto.lineSequence().mapNotNull { linha ->
        val partes = linha.trim().split(Regex("\\s+"), limit = 2)
        if (partes.size != 2 || !partes[0].matches(Regex("[0-9a-fA-F]{64}"))) return@mapNotNull null
        partes[1].trim().removePrefix("*").removePrefix("./") to partes[0].lowercase()
    }.toMap()
