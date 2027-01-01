package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.util.ErroAoInstalarVoz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private data class ArquivoPokka(val caminho: String, val bytes: Long, val sha256: String)

private data class PacotePokka(
    val id: String,
    val pastaRemota: String,
    val pastaLocal: String,
    val arquivos: List<ArquivoPokka>,
)

/**
 * Pesos do Pokka, baixados do Hugging Face na revisão fixada. Não há conversão: o arquivo baixado é o que o motor
 * lê.
 * Cada pacote tem a sua pasta em `filesDir/pokka/`.
 */
internal object PokkaModelManager {
    private const val BASE =
        "https://huggingface.co/bgub/pokka/resolve/1d01f1defb43f71f35869675f0dd00be3a366ed1/"
    private const val PASTA_RAIZ = "pokka"
    private const val MARGEM_ESPACO = 50L * 1024 * 1024
    private val instalacao = Mutex()

    // Tamanhos e SHA-256 exatos da revisão fixada.
    @Suppress("MagicNumber") // Tamanhos exatos dos arquivos, em bytes.
    private val comuns = listOf(
        ArquivoPokka(
            "tokenizer-v5.json", 961201L,
            "631b948cc618319785a833f1d210b2d4c4278e7a2690cc0d559578e771036b46",
        ),
        ArquivoPokka(
            "assets/en_us.json.gz", 1347651L,
            "321b89f9cb51f374bee52c06d29a12af8bace6319266568d37c61185163f99b0",
        ),
        ArquivoPokka(
            "assets/en_gb.json.gz", 1425942L,
            "d428710d59953a0025471750112ba8c60f2e9c355d6127cc3341d49097242a55",
        ),
        ArquivoPokka(
            "assets/en_pos.bin.gz", 1217674L,
            "bc01b62dbef62ebc5620f0b43671598dd4b2543bba663fc7e4ff4c46a21f5327",
        ),
    )

    @Suppress("MagicNumber") // Tamanhos exatos dos arquivos, em bytes.
    private val pacotes: Map<String, PacotePokka> = listOf(
        PacotePokka(
            id = PokkaVozes.PACOTE_MINI,
            pastaRemota = "pokka-mini-q8",
            pastaLocal = "mini-v1",
            arquivos = listOf(
                ArquivoPokka(
                    "config.json", 1687L,
                    "315296e750449ce832c087687698a7d61ffd7b29407d9e45d9b91c1812931cdf",
                ),
                ArquivoPokka(
                    "model.safetensors", 151480484L,
                    "67bc4bab4f51d418e4252bb4cdacfe4f68e52df6de38977519cc12731d7d869c",
                ),
            ) + comuns,
        ),
        PacotePokka(
            id = PokkaVozes.PACOTE_421M,
            pastaRemota = "pokka-q8",
            pastaLocal = "421m-v1",
            arquivos = listOf(
                ArquivoPokka(
                    "config.json", 1683L,
                    "183e9f4f1f28b9685738e921cbb7b7d7678fb9758fb85e503b3e94f42cc7807d",
                ),
                ArquivoPokka(
                    "model.safetensors", 486576568L,
                    "6283fb01fecf1e36088b493928cdfebee317fa2e717dec37798f9823c4264e90",
                ),
            ) + comuns,
        ),
    ).associateBy { it.id }

    fun bytesDoPacote(pacoteId: String): Long = pacotes.getValue(pacoteId).arquivos.sumOf { it.bytes }

    /** Pasta que guarda os pesos do pacote. */
    internal fun pastaDoPacote(ctx: Context, pacoteId: String): File =
        File(File(ctx.filesDir, PASTA_RAIZ), pacotes.getValue(pacoteId).pastaLocal)

    fun isReady(ctx: Context, pacoteId: String): Boolean {
        val spec = pacotes[pacoteId] ?: return false
        val dir = pastaDoPacote(ctx, pacoteId)
        return spec.arquivos.all { File(dir, it.caminho).length() == it.bytes }
    }

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean {
        val spec = PokkaVozes.spec(voiceId) ?: return false
        return isReady(ctx, spec.pacoteId)
    }

    fun tamanhoOcupado(ctx: Context, pacoteId: String): Long =
        pastaDoPacote(ctx, pacoteId).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun delete(ctx: Context, pacoteId: String) {
        pastaDoPacote(ctx, pacoteId).deleteRecursively()
    }

    suspend fun download(ctx: Context, pacoteId: String, progresso: (Float) -> Unit) {
        withContext(Dispatchers.IO) {
            val spec = pacotes.getValue(pacoteId)
            instalacao.withLock {
                if (!isReady(ctx, pacoteId)) instalar(ctx, spec, progresso)
                progresso(1f)
            }
        }
    }

    private suspend fun instalar(ctx: Context, spec: PacotePokka, progresso: (Float) -> Unit) {
        val dir = pastaDoPacote(ctx, spec.id).also { it.mkdirs() }
        val total = spec.arquivos.sumOf { it.bytes }
        // Arquivo já íntegro não baixa de novo; o que falta define o espaço necessário.
        val validos = spec.arquivos.associateWith { arquivoValido(File(dir, it.caminho), it) }
        verificarEspaco(ctx, dir, spec, validos)
        var completo = 0L
        var ultimo = 0f
        // O progresso nunca diminui.
        fun avisar(fracao: Float) {
            ultimo = maxOf(ultimo, fracao)
            progresso(ultimo)
        }
        for (item in spec.arquivos) {
            val destino = File(dir, item.caminho)
            destino.parentFile?.mkdirs()
            if (validos.getValue(item)) {
                completo += item.bytes
                avisar(completo.toFloat() / total)
                continue
            }
            var atual = File(dir, item.caminho + ".part").length()
            val url = "$BASE${spec.pastaRemota}/${item.caminho}"
            SupertonicAssetManager.downloadFileWithResume(url, destino) { delta ->
                atual += delta
                avisar((completo + atual.coerceAtMost(item.bytes)).toFloat() / total)
            }
            if (!arquivoValido(destino, item)) {
                destino.delete()
                throw erroDeInstalacao(ctx, R.string.pokka_corrompido)
            }
            completo += item.bytes
            avisar(completo.toFloat() / total)
        }
    }

    // Falta de espaço: o que falta baixar, mais uma margem de 50 MB.
    private fun verificarEspaco(ctx: Context, dir: File, spec: PacotePokka, validos: Map<ArquivoPokka, Boolean>) {
        val necessario = spec.arquivos.sumOf { faltaBaixar(dir, it, validos.getValue(it)) } + MARGEM_ESPACO
        val livre = dir.usableSpace
        if (livre < necessario) {
            val falta = Formatter.formatShortFileSize(ctx, necessario - livre)
            // O motivo é o texto genérico (ele não recebe argumentos); a mensagem leva o tamanho que falta.
            throw ErroAoInstalarVoz(
                R.string.erro_amigavel_sem_espaco,
                ctx.getString(R.string.pokka_sem_espaco, falta),
            )
        }
    }

    private fun erroDeInstalacao(ctx: Context, @StringRes motivo: Int) =
        ErroAoInstalarVoz(motivo, ctx.getString(motivo))
}

private fun arquivoValido(arquivo: File, item: ArquivoPokka): Boolean =
    arquivo.length() == item.bytes && sha256Hex(arquivo) == item.sha256

private fun faltaBaixar(dir: File, item: ArquivoPokka, valido: Boolean): Long =
    if (valido) 0L else (item.bytes - File(dir, item.caminho + ".part").length()).coerceAtLeast(0L)
