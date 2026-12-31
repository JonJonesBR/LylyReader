package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import com.jonjonesbr.audiobookgen.R
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Arquivos do pacote Phonon (`filesDir/phonon/40m`): modelo, tokenizer e as vozes (ver [PhononVozes]). */
internal object PhononModelManager {
    private const val TAG = "PhononModelManager"
    private const val SUBDIR = "phonon/40m"
    private const val SUFIXO_PARCIAL = ".part"
    /** Mensagem de download corrompido no idioma do app; o nome do motor não se traduz. */
    private fun mensagemCorrompido(ctx: Context): String = ctx.getString(R.string.erro_vozes_corrompidas, "Phonon")

    /** Pasta no formato de checkpoint do ptts. */
    fun pastaDoModelo(ctx: Context): File = File(ctx.filesDir, SUBDIR)

    private fun arquivo(ctx: Context, a: PhononVozes.Arquivo): File = File(pastaDoModelo(ctx), a.caminho)

    private fun isPronto(ctx: Context, a: PhononVozes.Arquivo): Boolean {
        val f = arquivo(ctx, a)
        return f.isFile && f.length() == a.bytes
    }

    fun isReady(ctx: Context): Boolean = PhononVozes.arquivos.all { isPronto(ctx, it) }

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean {
        val spec = PhononVozes.spec(voiceId) ?: return false
        return PhononVozes.arquivosDaVoz(spec).all { isPronto(ctx, it) }
    }

    fun tamanhoOcupado(ctx: Context): Long {
        val pasta = pastaDoModelo(ctx)
        return if (pasta.exists()) pasta.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    /** Apaga o pacote inteiro, inclusive `.part`. */
    fun delete(ctx: Context) {
        pastaDoModelo(ctx).deleteRecursively()
    }

    /**
     * Baixa só o que falta (ou está com tamanho errado), com retomada. O progresso é a soma dos bytes
     * de todos os arquivos. Cada arquivo é conferido por tamanho e, quando há, por SHA-256.
     */
    suspend fun download(ctx: Context, progresso: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val total = PhononVozes.bytesDoPacote
        var concluido = PhononVozes.arquivos.filter { isPronto(ctx, it) }.sumOf { it.bytes }
        progresso((concluido.toFloat() / total).coerceIn(0f, 1f))
        pastaDoModelo(ctx).mkdirs()
        for (item in PhononVozes.arquivos) {
            if (isPronto(ctx, item)) continue
            val destino = arquivo(ctx, item)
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
