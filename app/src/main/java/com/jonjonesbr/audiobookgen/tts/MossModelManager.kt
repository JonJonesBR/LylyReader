package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private data class ArquivoMoss(val base: String, val nome: String, val bytes: Long, val sha: String)

private data class PacoteMoss(
    val id: String,
    val subpasta: String,
    val shaPesos: String,
    val arquivos: List<ArquivoMoss>,
)

/** Instalação versionada dos pacotes MOSS. As referências pessoais ficam fora da pasta removível do modelo. */
internal object MossModelManager {
    private const val PT = "https://huggingface.co/marcosremar2/moss-nano-ptbr-4voices/resolve/" +
        "6e9a04bed84c8f061b7d345303dc2994322abc3e"
    private const val IASMIN = "https://huggingface.co/marcosremar2/moss-nano-ptbr-iasmin/resolve/" +
        "2ad4f462a61d6bc6c9ae6421a12c34c4af382ba1"
    private const val CODEC = "https://huggingface.co/OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX/resolve/" +
        "ceff0d0749bfb3fa2d61149794ec6feef0d1e1ae"
    private const val PESOS = "weights.data"
    private const val TAMANHO_PESOS = 218863616L
    private const val SHA_PESOS_4VOZES = "463243a219045814fd69b1735d746f2fd7decf461cf58707f6678347aece24b5"
    private const val SHA_PESOS_IASMIN = "47c7ba453da70a5781142ece70e5b50b2e7b10c5b1fdaa95dde03077761c86e0"
    private const val FRACAO_DOWNLOAD = 0.95f
    private val instalacao = Mutex()

    @Suppress("MagicNumber") // Tamanhos exatos das revisões fixadas, em bytes.
    private val compartilhados = listOf(
        ArquivoMoss(PT, "tokenizer.model", 470897L,
            "c353ee1479b536bf414c1b247f5542b6607fb8ae91320e5af1781fee200fddff"),
        ArquivoMoss(CODEC, "moss_audio_tokenizer_decode_shared.data", 44198912L,
            "e69d52e0f4e84ca27850557ee54face46632d3a5a16c89bd246c7c408466dcad"),
    )

    @Suppress("MagicNumber") // Tamanhos exatos das revisões fixadas, em bytes.
    private val pacotes = listOf(
        PacoteMoss(
            id = MossVozes.PACOTE_ID,
            subpasta = "moss/v1",
            shaPesos = SHA_PESOS_4VOZES,
            arquivos = listOf(
                ArquivoMoss(PT, "pytorch_model.bin", 285015275L,
                    "ffe0e9cfe61741beb1c305471092980cb853bd9bd6e02151d30ae63234a418ae"),
            ) + compartilhados + listOf(
                ArquivoMoss(CODEC, "moss_audio_tokenizer_encode.data", 44507136L,
                    "aa751265b2bab2887eac224484546b194875aa7494b607115439b3dc6b228a2c"),
                ArquivoMoss(CODEC, "moss_audio_tokenizer_encode.onnx", 815775L,
                    "eadea4a645abdcf98714c7aead122ee2ce7da6e080f9f80b977cd1ca8e19473a"),
            ),
        ),
        PacoteMoss(
            id = MossVozes.PACOTE_IASMIN,
            subpasta = "moss/iasmin",
            shaPesos = SHA_PESOS_IASMIN,
            arquivos = listOf(
                ArquivoMoss(IASMIN, "pytorch_model.bin", 285015275L,
                    "ac4696ca8b2e4badbb89f8f0578e314de9628f63cc3660fe4060c19eb3f59e37"),
            ) + compartilhados,
        ),
    ).associateBy { it.id }

    private val recursos = listOf("layout.txt", "prompts.txt")
    private val recursosObsoletos = listOf(
        "decode_step.onnx", "local_fixed_sampled_frame.onnx", "prefill.onnx", "stream.onnx"
    )
    val bytesDoPacote: Long get() = bytesDoPacote(MossVozes.PACOTE_ID)

    fun bytesDoPacote(pacoteId: String): Long = pacotes.getValue(pacoteId).arquivos.sumOf { it.bytes }

    fun pastaDoModelo(ctx: Context, pacoteId: String = MossVozes.PACOTE_ID): File =
        File(ctx.filesDir, pacotes.getValue(pacoteId).subpasta)

    fun isReady(ctx: Context, pacoteId: String = MossVozes.PACOTE_ID): Boolean {
        val spec = pacotes[pacoteId] ?: return false
        val dir = File(ctx.filesDir, spec.subpasta)
        return File(dir, PESOS).length() == TAMANHO_PESOS &&
            spec.arquivos.all { it.nome == "pytorch_model.bin" || File(dir, it.nome).length() == it.bytes }
    }

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean = when {
        MossVozes.spec(voiceId) != null -> isReady(ctx, MossVozes.pacoteDaVoz(voiceId))
        MossCustomVoices.file(ctx, voiceId) != null -> isReady(ctx, MossVozes.PACOTE_ID)
        else -> false
    }

    fun tamanhoOcupado(ctx: Context, pacoteId: String = MossVozes.PACOTE_ID): Long =
        pastaDoModelo(ctx, pacoteId).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(ctx: Context, pacoteId: String = MossVozes.PACOTE_ID) {
        pastaDoModelo(ctx, pacoteId).deleteRecursively()
    }

    suspend fun download(
        ctx: Context,
        pacoteId: String = MossVozes.PACOTE_ID,
        progresso: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val spec = pacotes.getValue(pacoteId)
        instalacao.withLock {
            if (!isReady(ctx, spec.id)) instalar(ctx, spec, progresso)
            progresso(1f)
        }
    }

    // Os metadados vêm do APK. Atualiza instalações anteriores e limpa grafos obsoletos.
    fun prepararPasta(ctx: Context, pacoteId: String = MossVozes.PACOTE_ID): File =
        pastaDoModelo(ctx, pacoteId).also { dir ->
            for (nome in recursos) {
                val dados = ctx.assets.open("moss/$nome").use { it.readBytes() }
                atualizarRecursoMoss(File(dir, nome), dados)
            }
            for (nome in recursosObsoletos) File(dir, nome).delete()
        }

    private suspend fun instalar(ctx: Context, spec: PacoteMoss, progresso: (Float) -> Unit) {
        val dir = File(ctx.filesDir, spec.subpasta)
        val total = spec.arquivos.sumOf { it.bytes }
        val outrasPastas = pacotes.values.filter { it.id != spec.id }.map { File(ctx.filesDir, it.subpasta) }
        dir.mkdirs()
        File(dir, PESOS).delete()
        prepararPasta(ctx, spec.id)
        var completo = 0L
        for (item in spec.arquivos) {
            val destino = File(dir, item.nome)
            val pronto = arquivoValido(destino, item) || reaproveitarArquivoMoss(outrasPastas, item, destino)
            if (!pronto) {
                var atual = File(dir, item.nome + ".part").length()
                SupertonicAssetManager.downloadFileWithResume("${item.base}/${item.nome}", destino) { delta ->
                    atual += delta
                    progresso(FRACAO_DOWNLOAD * (completo + atual.coerceAtMost(item.bytes)) / total)
                }
                if (!arquivoValido(destino, item)) {
                    destino.delete()
                    throw IOException("Arquivo MOSS corrompido. Tente novamente.")
                }
            }
            completo += item.bytes
            progresso(FRACAO_DOWNLOAD * completo / total)
        }
        converterPesosMoss(ctx, dir, TAMANHO_PESOS, spec.shaPesos)
    }
}

private fun arquivoValido(arquivo: File, item: ArquivoMoss): Boolean =
    arquivo.length() == item.bytes && sha256Hex(arquivo) == item.sha

private fun reaproveitarArquivoMoss(outrasPastas: List<File>, item: ArquivoMoss, destino: File): Boolean {
    val origem = if (item.nome == "pytorch_model.bin") null else {
        outrasPastas.map { File(it, item.nome) }.firstOrNull { arquivoValido(it, item) }
    }
    if (origem != null) {
        destino.delete()
        val vinculado = try {
            Os.link(origem.absolutePath, destino.absolutePath)
            true
        } catch (_: ErrnoException) {
            false
        }
        if (!vinculado) {
            val tmp = File.createTempFile("moss-share", ".tmp", destino.parentFile)
            try {
                origem.copyTo(tmp, overwrite = true)
                tmp.renameTo(destino)
            } finally {
                tmp.delete()
            }
        }
    }
    return origem != null && arquivoValido(destino, item)
}

private suspend fun converterPesosMoss(ctx: Context, dir: File, tamanhoEsperado: Long, shaEsperado: String) {
    val tmp = File(dir, "weights.tmp")
    try {
        val erro = MossProcessClient.converter(ctx, dir)
        if (erro != null) throw IOException(erro)
        if (tmp.length() != tamanhoEsperado || sha256Hex(tmp) != shaEsperado ||
            !tmp.renameTo(File(dir, "weights.data"))
        ) {
            throw IOException("Falha ao preparar pesos MOSS.")
        }
        File(dir, "pytorch_model.bin").delete()
    } finally {
        tmp.delete()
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
