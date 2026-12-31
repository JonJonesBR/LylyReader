package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Gerencia os arquivos dos pacotes KittenTTS 2 em `filesDir/kitten/<pacote>`.
 * Cada `.onnx` e `.npz` tem o SHA-256 conferido contra o hash fixo em [KittenVozes].
 */
internal object KittenModelManager {
    private const val TAG = "KittenModelManager"
    private const val SUFIXO_PARCIAL = ".part"
    /** Mensagem de download corrompido no idioma do app; o nome do motor não se traduz. */
    private fun mensagemCorrompido(ctx: Context): String = ctx.getString(R.string.erro_vozes_corrompidas, "KittenTTS 2")

    fun dir(ctx: Context, pacote: KittenVozes.Pacote): File = File(ctx.filesDir, pacote.subdir)

    fun arquivo(ctx: Context, pacote: KittenVozes.Pacote, nome: String): File = File(dir(ctx, pacote), nome)

    fun modelo(ctx: Context, pacote: KittenVozes.Pacote): File = arquivo(ctx, pacote, pacote.modelo)

    fun url(pacote: KittenVozes.Pacote, nome: String): String = "${pacote.urlBase}/$nome"

    fun isReady(ctx: Context, pacoteId: String): Boolean {
        val pacote = KittenVozes.pacote(pacoteId) ?: return false
        return pacote.arquivos.all { arquivo(ctx, pacote, it).let { f -> f.isFile && f.length() > 0L } }
    }

    fun tamanhoOcupado(ctx: Context, pacoteId: String? = null): Long {
        val alvo = if (pacoteId == null) KittenVozes.pacotes else listOfNotNull(KittenVozes.pacote(pacoteId))
        return alvo.sumOf { pacote ->
            val pasta = dir(ctx, pacote)
            if (pasta.exists()) pasta.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        }
    }

    fun delete(ctx: Context, pacoteId: String? = null) {
        val alvo = if (pacoteId == null) KittenVozes.pacotes else listOfNotNull(KittenVozes.pacote(pacoteId))
        alvo.forEach { dir(ctx, it).deleteRecursively() }
    }

    suspend fun download(ctx: Context, pacoteId: String, progresso: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val pacote = KittenVozes.pacote(pacoteId)
                ?: throw IOException("Pacote KittenTTS 2 desconhecido: $pacoteId")
            dir(ctx, pacote).mkdirs()
            var baixado = 0L
            val total = pacote.bytesEstimados.coerceAtLeast(1L)
            progresso(0f)
            for (nome in pacote.arquivos) {
                val destino = arquivo(ctx, pacote, nome)
                if (!(destino.isFile && destino.length() > 0L)) {
                    SupertonicAssetManager.downloadFileWithResume(url(pacote, nome), destino) { bytes ->
                        baixado += bytes
                        progresso((baixado.toFloat() / total).coerceIn(0f, LIMITE_ANTES_DE_CONCLUIR))
                    }
                }
                conferir(ctx, pacote, destino)
            }
            progresso(1f)
        }

    private fun conferir(ctx: Context, pacote: KittenVozes.Pacote, destino: File) {
        val esperado = pacote.sha256Arquivos[destino.name] ?: return
        val obtido = sha256Hex(destino)
        if (obtido != esperado) {
            Log.e(TAG, "Arquivo ${destino.name} não confere com o SHA-256 esperado")
            destino.delete()
            File(destino.parentFile, destino.name + SUFIXO_PARCIAL).delete()
            throw IOException(mensagemCorrompido(ctx))
        }
    }

    private const val LIMITE_ANTES_DE_CONCLUIR = 0.99f
}
