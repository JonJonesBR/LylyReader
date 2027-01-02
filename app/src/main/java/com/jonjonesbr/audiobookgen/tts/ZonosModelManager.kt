package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.ErroAoInstalarVoz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private data class ArquivoZonos(
    val remoto: String,
    val bytes: Long,
    val sha256: String,
    val preparado: String,
    val bytesPreparado: Long,
)

/**
 * Pesos do ZONOS3-Mini: baixados do Hugging Face na revisão fixada e convertidos no aparelho, uma vez.
 * A pasta `zonos/v1` muda quando o formato dos pesos preparados mudar (nova versão do ggml).
 */
internal object ZonosModelManager {
    private const val BASE =
        "https://huggingface.co/Zyphra/ZONOS3-Mini/resolve/8843977b1f3340c2bd8d7082692809ad5189e33c/gguf/"
    private const val PASTA_RAIZ = "zonos"
    private const val PASTA_VERSAO = "v1"
    private const val FRACAO_DOWNLOAD = 0.96f
    private const val MARGEM_ESPACO = 100L * 1024 * 1024
    private val instalacao = Mutex()

    // Decodificador primeiro: o pico de espaço em disco fica menor.
    @Suppress("MagicNumber") // Tamanhos exatos dos arquivos da revisão fixada, em bytes.
    private val arquivos = listOf(
        ArquivoZonos(
            remoto = "zac-keep2.gguf",
            bytes = 452_325_440L,
            sha256 = "834e5b70b88294afc3c702a478487e0664dcc6b574c16fc6167d72444aabeafd",
            preparado = "decodificador.gguf",
            bytesPreparado = 236_627_296L,
        ),
        ArquivoZonos(
            remoto = "backbone-ptq.gguf",
            bytes = 663_150_624L,
            sha256 = "66fceb6d73a8c30bde80249e4112bb308380ab7f3384fa11c8e4048115e4ceec",
            preparado = "linguagem.gguf",
            bytesPreparado = 623_811_744L,
        ),
    )

    val bytesDoPacote: Long = arquivos.sumOf { it.bytes }

    /** Pasta que guarda os pesos preparados (`linguagem.gguf` e `decodificador.gguf`). */
    internal fun pastaDoModelo(ctx: Context): File = File(File(ctx.filesDir, PASTA_RAIZ), PASTA_VERSAO)

    fun isReady(ctx: Context): Boolean {
        val dir = pastaDoModelo(ctx)
        return arquivos.all { File(dir, it.preparado).length() > 0L }
    }

    fun tamanhoOcupado(ctx: Context): Long = pastaDoModelo(ctx).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(ctx: Context) {
        File(ctx.filesDir, PASTA_RAIZ).deleteRecursively()
    }

    suspend fun download(ctx: Context, progresso: (Float) -> Unit) {
        withContext(Dispatchers.IO) {
            if (!ZonosCompatibilidade.suportado) {
                throw erroDeInstalacao(ctx, R.string.zonos_incompativel)
            }
            instalacao.withLock {
                if (!isReady(ctx)) instalar(ctx, progresso)
                progresso(1f)
            }
        }
    }

    private suspend fun instalar(ctx: Context, progresso: (Float) -> Unit) {
        val dir = pastaDoModelo(ctx).also { it.mkdirs() }
        val total = bytesDoPacote
        var concluido = 0L
        var ultimo = 0f
        // O progresso nunca diminui: o download ocupa até 96%, o resto fica para a conversão.
        fun avisar(fracao: Float) {
            ultimo = maxOf(ultimo, fracao)
            progresso(ultimo)
        }
        for (item in arquivos) {
            val original = File(dir, item.remoto)
            if (File(dir, item.preparado).length() > 0L) {
                original.delete()
                concluido += item.bytes
                avisar(FRACAO_DOWNLOAD * concluido / total)
                continue
            }
            File(dir, item.preparado + ".parcial").delete()
            val baixado = conferido(original, item)
            verificarEspaco(ctx, dir, item, baixado)
            if (!baixado) {
                var atual = File(dir, item.remoto + ".part").length()
                SupertonicAssetManager.downloadFileWithResume("$BASE${item.remoto}", original) { delta ->
                    atual += delta
                    avisar(FRACAO_DOWNLOAD * (concluido + atual.coerceAtMost(item.bytes)) / total)
                }
                if (!conferido(original, item)) {
                    original.delete()
                    throw erroDeInstalacao(ctx, R.string.zonos_corrompido)
                }
            }
            currentCoroutineContext().ensureActive()
            converter(ctx, original, File(dir, item.preparado), item.bytesPreparado)
            original.delete()
            concluido += item.bytes
            avisar(FRACAO_DOWNLOAD * concluido / total)
        }
    }

    private fun conferido(original: File, item: ArquivoZonos): Boolean =
        original.length() == item.bytes && sha256Hex(original) == item.sha256

    // O motor apaga o arquivo parcial quando falha; o original fica, e a próxima tentativa só converte.
    private fun converter(ctx: Context, original: File, preparado: File, bytesPreparado: Long) {
        try {
            ZonosJni.convert(original.absolutePath.toByteArray(), preparado.absolutePath.toByteArray())
        } catch (e: IllegalStateException) {
            val semEspaco = original.usableSpace < bytesPreparado
            val motivo = if (semEspaco) R.string.erro_amigavel_sem_espaco else R.string.dl_central_erro_verificacao
            throw erroDeInstalacao(ctx, motivo, e)
        }
    }

    private fun erroDeInstalacao(ctx: Context, @StringRes motivo: Int, causa: Throwable? = null) =
        ErroAoInstalarVoz(motivo, ctx.getString(motivo), causa)

    // Falta de espaço: o que falta baixar (nada, se já está [baixado]), mais o preparado e uma margem de 100 MB.
    private fun verificarEspaco(ctx: Context, dir: File, item: ArquivoZonos, baixado: Boolean) {
        val parcial = File(dir, item.remoto + ".part").length()
        val faltaBaixar = if (baixado) 0L else (item.bytes - parcial).coerceAtLeast(0L)
        val necessario = faltaBaixar + item.bytesPreparado + MARGEM_ESPACO
        val livre = dir.usableSpace
        if (livre < necessario) {
            val falta = Formatter.formatShortFileSize(ctx, necessario - livre)
            throw ErroAoInstalarVoz(
                R.string.erro_amigavel_sem_espaco, ctx.getString(R.string.zonos_sem_espaco, falta)
            )
        }
    }
}
