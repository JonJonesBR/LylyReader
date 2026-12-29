package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Instalação versionada. As referências pessoais ficam fora da pasta removível do modelo. */
internal object MossModelManager {
    private const val PT = "https://huggingface.co/marcosremar2/moss-nano-ptbr-4voices/resolve/" +
        "6e9a04bed84c8f061b7d345303dc2994322abc3e"
    private const val CODEC = "https://huggingface.co/OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX/resolve/" +
        "ceff0d0749bfb3fa2d61149794ec6feef0d1e1ae"
    private const val PESOS = "weights.data"
    private const val TAMANHO_PESOS = 218863616L
    private const val SHA_PESOS = "463243a219045814fd69b1735d746f2fd7decf461cf58707f6678347aece24b5"
    private const val FRACAO_DOWNLOAD = 0.95f
    private val instalacao = Mutex()

    private data class Arquivo(val base: String, val nome: String, val bytes: Long, val sha: String)

    @Suppress("MagicNumber") // Tamanhos exatos da revisão fixada, em bytes.
    private val arquivos = listOf(
        Arquivo(PT, "pytorch_model.bin", 285015275L,
            "ffe0e9cfe61741beb1c305471092980cb853bd9bd6e02151d30ae63234a418ae"),
        Arquivo(PT, "tokenizer.model", 470897L,
            "c353ee1479b536bf414c1b247f5542b6607fb8ae91320e5af1781fee200fddff"),
        Arquivo(CODEC, "moss_audio_tokenizer_decode_shared.data", 44198912L,
            "e69d52e0f4e84ca27850557ee54face46632d3a5a16c89bd246c7c408466dcad"),
        Arquivo(CODEC, "moss_audio_tokenizer_encode.data", 44507136L,
            "aa751265b2bab2887eac224484546b194875aa7494b607115439b3dc6b228a2c"),
        Arquivo(CODEC, "moss_audio_tokenizer_encode.onnx", 815775L,
            "eadea4a645abdcf98714c7aead122ee2ce7da6e080f9f80b977cd1ca8e19473a"),
    )
    private val recursos = listOf("layout.txt", "prompts.txt")
    private val recursosObsoletos = listOf(
        "decode_step.onnx", "local_fixed_sampled_frame.onnx", "prefill.onnx", "stream.onnx"
    )
    val bytesDoPacote = arquivos.sumOf { it.bytes }

    fun pastaDoModelo(ctx: Context) = File(ctx.filesDir, "moss/v1")

    fun isReady(ctx: Context): Boolean {
        val dir = pastaDoModelo(ctx)
        return File(dir, PESOS).length() == TAMANHO_PESOS &&
            arquivos.all { it.nome == "pytorch_model.bin" || File(dir, it.nome).length() == it.bytes }
    }

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean =
        (MossVozes.spec(voiceId) != null || MossCustomVoices.file(ctx, voiceId) != null) && isReady(ctx)

    fun tamanhoOcupado(ctx: Context): Long = pastaDoModelo(ctx).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(ctx: Context) {
        pastaDoModelo(ctx).deleteRecursively()
    }

    suspend fun download(ctx: Context, progresso: (Float) -> Unit) = withContext(Dispatchers.IO) {
        instalacao.withLock {
            if (!isReady(ctx)) instalar(ctx, progresso)
            progresso(1f)
        }
    }

    // Os metadados vêm do APK. Atualiza instalações anteriores e limpa grafos obsoletos.
    fun prepararPasta(ctx: Context): File = pastaDoModelo(ctx).also { dir ->
        for (nome in recursos) {
            val dados = ctx.assets.open("moss/$nome").use { it.readBytes() }
            atualizarRecursoMoss(File(dir, nome), dados)
        }
        for (nome in recursosObsoletos) File(dir, nome).delete()
    }

    private suspend fun instalar(ctx: Context, progresso: (Float) -> Unit) {
        val dir = pastaDoModelo(ctx)
        dir.mkdirs()
        File(dir, PESOS).delete()
        prepararPasta(ctx)
        var completo = 0L
        for (item in arquivos) {
            val destino = File(dir, item.nome)
            if (destino.length() != item.bytes || sha256Hex(destino) != item.sha) {
                var atual = File(dir, item.nome + ".part").length()
                SupertonicAssetManager.downloadFileWithResume("${item.base}/${item.nome}", destino) { delta ->
                    atual += delta
                    progresso(FRACAO_DOWNLOAD * (completo + atual.coerceAtMost(item.bytes)) / bytesDoPacote)
                }
                if (destino.length() != item.bytes || sha256Hex(destino) != item.sha) {
                    destino.delete()
                    throw IOException("Arquivo MOSS corrompido. Tente novamente.")
                }
            }
            completo += item.bytes
        }
        converter(dir)
    }

    private fun converter(dir: File) {
        val tmp = File(dir, "weights.tmp")
        try {
            MossJni.convert(dir.absolutePath.toByteArray())
            if (tmp.length() != TAMANHO_PESOS || sha256Hex(tmp) != SHA_PESOS || !tmp.renameTo(File(dir, PESOS))) {
                throw IOException("Falha ao preparar pesos MOSS.")
            }
            File(dir, "pytorch_model.bin").delete()
        } finally {
            tmp.delete()
        }
    }
}

internal fun atualizarRecursoMoss(destino: File, dados: ByteArray) {
    if (destino.length() == dados.size.toLong() && destino.readBytes().contentEquals(dados)) return
    val tmp = File.createTempFile("moss", ".tmp", destino.parentFile)
    try {
        tmp.writeBytes(dados)
        if (!tmp.renameTo(destino)) throw IOException("Falha ao atualizar recurso MOSS.")
    } finally {
        tmp.delete()
    }
}
