package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Arquivos dos pacotes Phonon (`filesDir/phonon/40m` e `filesDir/phonon/40m-pt`), ver [PhononVozes]. */
internal object PhononModelManager {
    private const val TAG = "PhononModelManager"
    private const val SUFIXO_PARCIAL = ".part"
    /** Mensagem de download corrompido no idioma do app; o nome do motor não se traduz. */
    private fun mensagemCorrompido(ctx: Context): String = ctx.getString(R.string.erro_vozes_corrompidas, "Phonon")

    /** Pasta de um pacote, no formato de checkpoint do ptts. */
    fun pastaDoModelo(ctx: Context, pacoteId: String): File = File(ctx.filesDir, PhononVozes.pastaLocal(pacoteId))

    private fun arquivo(ctx: Context, pacoteId: String, a: PhononVozes.Arquivo): File =
        File(pastaDoModelo(ctx, pacoteId), a.caminho)

    private fun isPronto(ctx: Context, pacoteId: String, a: PhononVozes.Arquivo): Boolean {
        val f = arquivo(ctx, pacoteId, a)
        return f.isFile && f.length() == a.bytes
    }

    fun isReady(ctx: Context, pacoteId: String): Boolean =
        PhononVozes.arquivos(pacoteId).all { isPronto(ctx, pacoteId, it) }

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean {
        val spec = PhononVozes.spec(voiceId) ?: return false
        return PhononVozes.arquivosDaVoz(spec).all { isPronto(ctx, spec.pacoteId, it) }
    }

    fun tamanhoOcupado(ctx: Context, pacoteId: String): Long {
        val pasta = pastaDoModelo(ctx, pacoteId)
        return if (pasta.exists()) pasta.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    /** Apaga o pacote inteiro, inclusive `.part`. Não toca na pasta do outro pacote. */
    fun delete(ctx: Context, pacoteId: String) {
        pastaDoModelo(ctx, pacoteId).deleteRecursively()
    }

    /**
     * Baixa só o que falta (ou está com tamanho errado) do pacote, com retomada. O progresso é a soma dos
     * bytes de todos os arquivos do pacote. Cada arquivo é conferido por tamanho e, quando há, por SHA-256.
     */
    suspend fun download(ctx: Context, pacoteId: String, progresso: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val total = PhononVozes.bytesDoPacote(pacoteId)
        val arquivos = PhononVozes.arquivos(pacoteId)
        var concluido = arquivos.filter { isPronto(ctx, pacoteId, it) }.sumOf { it.bytes }
        progresso((concluido.toFloat() / total).coerceIn(0f, 1f))
        pastaDoModelo(ctx, pacoteId).mkdirs()
        for (item in arquivos) {
            if (isPronto(ctx, pacoteId, item)) continue
            val destino = arquivo(ctx, pacoteId, item)
            destino.parentFile?.mkdirs()
            val parcialAntes = File(destino.parentFile, destino.name + SUFIXO_PARCIAL)
                .let { if (it.isFile) it.length() else 0L }
            var baixado = concluido + parcialAntes
            SupertonicAssetManager.downloadFileWithResume(item.url, destino) { bytes ->
                baixado += bytes
                progresso((baixado.toFloat() / total).coerceIn(0f, 1f))
            }
            val confere = destino.length() == item.bytes && (item.sha256 == null || sha256Hex(destino) == item.sha256)
            if (!confere) {
                Log.e(TAG, "Arquivo ${item.caminho} não confere: tamanho=${destino.length()} esperado=${item.bytes}")
                destino.delete()
                throw IOException(mensagemCorrompido(ctx))
            }
            concluido += item.bytes
        }
        progresso(1f)
    }
}
