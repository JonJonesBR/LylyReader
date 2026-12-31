package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Gerencia os arquivos locais do NeuTTS Mini 1 (`filesDir/neutts/mini1/`):
 * - backbone e decoder GGUF (obrigatórios para sintetizar);
 * - encoder de voz GGUF (opcional, usado só na criação de vozes clonadas `.mtv`);
 * - vozes fixas `.mtv` (6 PT-BR curadas embutidas no APK + 6 baixadas do repositório público
 *   `neuphonic/neutts`);
 * - pasta `neutts-data/` descompactada dos assets do APK para a normalização nativa.
 */
@Suppress("TooManyFunctions")
internal object NeuTtsModelManager {
    private const val TAG = "NeuTtsModelManager"
    private const val SUBDIR_MODELO = "neutts/mini1"
    private const val SUBDIR_VOZES = "voices"
    private const val SUBDIR_DADOS = "neutts/data"
    private const val ASSET_DADOS = "neutts-data"
    private const val MARCA_DADOS = ".neutts-data-v1"
    private const val TETO_PROGRESSO_IMPORTACAO = 0.9f

    enum class TipoErroHf {
        SEM_TOKEN,
        TOKEN_INVALIDO,
        TERMOS_NAO_ACEITOS,
    }

    class ErroAcessoHuggingFace(val tipo: TipoErroHf, mensagem: String) : IOException(mensagem)

    data class ResultadoImportacao(
        val arquivosImportados: List<String>,
        val modeloPronto: Boolean,
        val encoderPronto: Boolean,
    )

    fun pastaDoModelo(ctx: Context): File = File(ctx.filesDir, SUBDIR_MODELO)

    fun arquivoBackbone(ctx: Context): File = File(pastaDoModelo(ctx), NeuTtsVozes.ARQUIVO_BACKBONE)

    fun arquivoDecoder(ctx: Context): File = File(pastaDoModelo(ctx), NeuTtsVozes.ARQUIVO_DECODER)

    fun arquivoEncoder(ctx: Context): File = File(pastaDoModelo(ctx), NeuTtsVozes.ARQUIVO_ENCODER)

    fun arquivoSha256Sums(ctx: Context): File = File(pastaDoModelo(ctx), NeuTtsVozes.ARQUIVO_SHA256SUMS)

    fun arquivoVozFixa(ctx: Context, spec: NeuTtsVozes.Spec): File =
        File(File(pastaDoModelo(ctx), SUBDIR_VOZES), spec.arquivoMtv)

    fun isModeloBasePronto(ctx: Context): Boolean =
        NeuTtsDownloader.arquivoGgufValido(arquivoBackbone(ctx)) &&
            NeuTtsDownloader.arquivoGgufValido(arquivoDecoder(ctx))

    fun isReady(ctx: Context): Boolean =
        isModeloBasePronto(ctx) && NeuTtsVozes.todas.all { isVozFixaPronta(ctx, it) }

    fun isEncoderReady(ctx: Context): Boolean = NeuTtsDownloader.arquivoGgufValido(arquivoEncoder(ctx))

    fun isProntoParaVoz(ctx: Context, voiceId: String): Boolean {
        val fixa = NeuTtsVozes.spec(voiceId)
        val vozPronta = if (fixa != null) isVozFixaPronta(ctx, fixa) else NeuTtsCustomVoices.file(ctx, voiceId) != null
        return isModeloBasePronto(ctx) && vozPronta
    }

    fun tamanhoOcupado(ctx: Context): Long {
        val pasta = pastaDoModelo(ctx)
        return if (pasta.exists()) pasta.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    fun delete(ctx: Context) {
        pastaDoModelo(ctx).deleteRecursively()
        File(ctx.filesDir, SUBDIR_DADOS).deleteRecursively()
    }

    /** Extrai `assets/neutts-data/` para o sistema de arquivos (caminho real exigido por `neutts_options.data_dir`). */
    @Synchronized
    fun garantirDataDir(ctx: Context): File? {
        val destino = File(ctx.filesDir, SUBDIR_DADOS)
        val marca = File(destino, MARCA_DADOS)
        if (marca.isFile) return destino
        val listaRaiz = runCatching { ctx.assets.list(ASSET_DADOS) }.getOrNull()
        val extraido = if (listaRaiz.isNullOrEmpty()) {
            null
        } else {
            destino.deleteRecursively()
            destino.mkdirs()
            NeuTtsDownloader.copiarPastaAssets(ctx, ASSET_DADOS, destino)
            marca.writeText(NeuTtsVozes.COMMIT_REPO, Charsets.UTF_8)
            destino
        }
        return extraido
    }

    /**
     * Garante que a voz fixa `.mtv` exista no disco. Para vozes embutidas no APK (`assetMtv`),
     * extrai sob demanda e confere tamanho e SHA-256 antes de disponibilizar o arquivo.
     */
    @Synchronized
    fun garantirVozFixa(ctx: Context, spec: NeuTtsVozes.Spec): File? {
        val destino = arquivoVozFixa(ctx, spec)
        val pronta = destino.isFile && destino.length() == spec.bytes
        val asset = spec.assetMtv
        return when {
            pronta -> destino
            asset != null -> extrairVozEmbutida(ctx, asset, spec, destino)
            else -> null
        }
    }

    /**
     * Baixa as vozes fixas `.mtv` (GitHub público) e os pesos GGUF do `neuphonic/neutts-mini-1`
     * usando o token Hugging Face salvo pelo usuário. Confere SHA-256 contra `SHA256SUMS`.
     */
    suspend fun download(
        ctx: Context,
        incluirEncoder: Boolean = false,
        progresso: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        pastaDoModelo(ctx).mkdirs()
        val itensGguf = buildList {
            add(NeuTtsVozes.ARQUIVO_BACKBONE to NeuTtsVozes.BYTES_ESTIMADOS_BACKBONE)
            add(NeuTtsVozes.ARQUIVO_DECODER to NeuTtsVozes.BYTES_ESTIMADOS_DECODER)
            if (incluirEncoder) add(NeuTtsVozes.ARQUIVO_ENCODER to NeuTtsVozes.BYTES_ESTIMADOS_ENCODER)
        }
        val total = NeuTtsVozes.bytesVozesRemotas + itensGguf.sumOf { it.second }
        var concluido = baixarVozesFixas(ctx, total, 0L, progresso)
        val faltantes = itensGguf.filter { (nome, _) ->
            !NeuTtsDownloader.arquivoGgufValido(File(pastaDoModelo(ctx), nome))
        }
        if (faltantes.isNotEmpty()) {
            val token = NeuTtsDownloader.exigirTokenHf(ctx)
            val hashes = baixarELerSha256Sums(ctx, token)
            concluido += itensGguf
                .filter { (nome, _) -> NeuTtsDownloader.arquivoGgufValido(File(pastaDoModelo(ctx), nome)) }
                .sumOf { it.second }
            progresso((concluido.toFloat() / total).coerceIn(0f, 1f))
            for ((nome, estimativa) in faltantes) {
                val destino = File(pastaDoModelo(ctx), nome)
                var baixado = concluido + NeuTtsDownloader.tamanhoParcial(destino)
                NeuTtsDownloader.baixarComTokenERetomada(NeuTtsVozes.urlModeloHf(nome), destino, token) { lidos ->
                    baixado += lidos
                    progresso((baixado.toFloat() / total).coerceIn(0f, 1f))
                }
                NeuTtsDownloader.validarGgufBaixado(destino, hashes[nome])
                concluido += estimativa
                progresso((concluido.toFloat() / total).coerceIn(0f, 1f))
            }
        }
        progresso(1f)
    }

    /** Baixa apenas o encoder opcional (`neutts-voice-encoder-q8_0.gguf`) para clonagem de voz. */
    suspend fun downloadEncoder(ctx: Context, progresso: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (!isEncoderReady(ctx)) {
            pastaDoModelo(ctx).mkdirs()
            val token = NeuTtsDownloader.exigirTokenHf(ctx)
            val hashes = baixarELerSha256Sums(ctx, token)
            val destino = arquivoEncoder(ctx)
            val total = NeuTtsVozes.BYTES_ESTIMADOS_ENCODER
            var baixado = NeuTtsDownloader.tamanhoParcial(destino)
            progresso((baixado.toFloat() / total).coerceIn(0f, 1f))
            val url = NeuTtsVozes.urlModeloHf(NeuTtsVozes.ARQUIVO_ENCODER)
            NeuTtsDownloader.baixarComTokenERetomada(url, destino, token) { lidos ->
                baixado += lidos
                progresso((baixado.toFloat() / total).coerceIn(0f, 1f))
            }
            NeuTtsDownloader.validarGgufBaixado(destino, hashes[NeuTtsVozes.ARQUIVO_ENCODER])
        }
        progresso(1f)
    }

    /** Importa GGUFs e opcionalmente `SHA256SUMS` via SAF e completa as vozes fixas `.mtv` públicas. */
    suspend fun importarArquivosLocais(
        ctx: Context,
        uris: List<Uri>,
        progresso: (Float) -> Unit = {},
    ): ResultadoImportacao = withContext(Dispatchers.IO) {
        pastaDoModelo(ctx).mkdirs()
        val reconhecidos = setOf(
            NeuTtsVozes.ARQUIVO_BACKBONE,
            NeuTtsVozes.ARQUIVO_DECODER,
            NeuTtsVozes.ARQUIVO_ENCODER,
            NeuTtsVozes.ARQUIVO_SHA256SUMS,
        )
        val importados = mutableListOf<String>()
        uris.forEachIndexed { idx, uri ->
            val nome = NeuTtsDownloader.nomeDeUri(ctx, uri)
            if (nome in reconhecidos) {
                importarUmArquivo(ctx, uri, nome)
                importados += nome
                progresso(((idx + 1).toFloat() / (uris.size + 1)).coerceIn(0f, TETO_PROGRESSO_IMPORTACAO))
            }
        }
        validarImportadosComSha256(ctx, importados)
        if (isModeloBasePronto(ctx) && !isReady(ctx)) {
            runCatching { baixarVozesFixas(ctx, NeuTtsVozes.bytesVozesRemotas, 0L) {} }
                .onFailure { Log.w(TAG, "Vozes fixas .mtv serão baixadas quando houver rede: ${it.message}") }
        }
        progresso(1f)
        ResultadoImportacao(importados, isReady(ctx), isEncoderReady(ctx))
    }

    internal fun parseSha256Sums(conteudo: String): Map<String, String> = NeuTtsDownloader.parseSha256Sums(conteudo)

    internal fun validarCabecalhoGguf(arquivo: File): Boolean = NeuTtsDownloader.validarCabecalhoGguf(arquivo)

    internal fun mapearErroHttpHf(codigo: Int): ErroAcessoHuggingFace? = NeuTtsDownloader.mapearErroHttpHf(codigo)

    private fun importarUmArquivo(ctx: Context, uri: Uri, nome: String) {
        val destino = File(pastaDoModelo(ctx), nome)
        val temp = File(pastaDoModelo(ctx), "$nome.import")
        try {
            copiarUriParaTemp(ctx, uri, nome, temp)
            if (nome.endsWith(".gguf") && !NeuTtsDownloader.validarCabecalhoGguf(temp)) {
                throw IOException("Arquivo $nome não é um modelo GGUF válido.")
            }
            if (destino.exists()) destino.delete()
            if (!temp.renameTo(destino)) {
                throw IOException("Não foi possível salvar $nome no armazenamento do app.")
            }
        } finally {
            // Qualquer falha (cópia, cabeçalho ou rename) apaga o temporário; depois do rename ele já não existe.
            temp.delete()
        }
    }

    private fun validarImportadosComSha256(ctx: Context, importados: List<String>) {
        val sumsFile = arquivoSha256Sums(ctx)
        if (!sumsFile.isFile) return
        val hashes = NeuTtsDownloader.parseSha256Sums(sumsFile.readText(Charsets.UTF_8))
        importados.filter { it.endsWith(".gguf") }.forEach { nome ->
            NeuTtsDownloader.validarGgufBaixado(File(pastaDoModelo(ctx), nome), hashes[nome])
        }
    }

    private fun isVozFixaPronta(ctx: Context, spec: NeuTtsVozes.Spec): Boolean {
        val f = arquivoVozFixa(ctx, spec)
        return spec.embutidaNoApk || (f.isFile && f.length() == spec.bytes)
    }

    private fun extrairVozEmbutida(
        ctx: Context,
        asset: String,
        spec: NeuTtsVozes.Spec,
        destino: File,
    ): File? = runCatching {
        destino.parentFile?.mkdirs()
        val temp = File(destino.parentFile, "${destino.name}.tmp")
        ctx.assets.open(asset).use { entrada ->
            FileOutputStream(temp).use { saida -> entrada.copyTo(saida, IMPORT_BUFFER_BYTES) }
        }
        val ok = temp.length() == spec.bytes && sha256Hex(temp) == spec.sha256
        val pronto = ok && (!destino.exists() || destino.delete())
        if (pronto && temp.renameTo(destino)) {
            destino
        } else {
            temp.delete()
            Log.e(TAG, "Falha ao validar ou mover voz embutida ${spec.nome}")
            null
        }
    }.onFailure { Log.e(TAG, "Falha ao extrair voz ${spec.nome}: ${it.message}", it) }.getOrNull()

    private suspend fun baixarVozesFixas(
        ctx: Context,
        total: Long,
        baseConcluido: Long,
        progresso: (Float) -> Unit,
    ): Long {
        NeuTtsVozes.todas.filter { it.embutidaNoApk }.forEach { garantirVozFixa(ctx, it) }
        var concluido = baseConcluido
        for (spec in NeuTtsVozes.todas.filterNot { it.embutidaNoApk }) {
            val destino = arquivoVozFixa(ctx, spec)
            val url = spec.urlMtv
            if ((!destino.isFile || destino.length() != spec.bytes) && url != null) {
                destino.parentFile?.mkdirs()
                var baixado = concluido + NeuTtsDownloader.tamanhoParcial(destino)
                SupertonicAssetManager.downloadFileWithResume(url, destino) { bytes ->
                    baixado += bytes
                    if (total > 0L) progresso((baixado.toFloat() / total).coerceIn(0f, 1f))
                }
                if (destino.length() != spec.bytes || sha256Hex(destino) != spec.sha256) {
                    destino.delete()
                    throw IOException("Voz ${spec.nome} do NeuTTS chegou corrompida. Tente baixar de novo.")
                }
            }
            concluido += spec.bytes
        }
        return concluido - baseConcluido
    }

    private fun baixarELerSha256Sums(ctx: Context, token: String): Map<String, String> {
        val destino = arquivoSha256Sums(ctx)
        val url = NeuTtsVozes.urlModeloHf(NeuTtsVozes.ARQUIVO_SHA256SUMS)
        NeuTtsDownloader.baixarComTokenERetomada(url, destino, token) {}
        return NeuTtsDownloader.parseSha256Sums(destino.readText(Charsets.UTF_8))
    }
}

private const val IMPORT_BUFFER_BYTES = 16 * 1024

private fun copiarUriParaTemp(ctx: Context, uri: Uri, nome: String, temp: File) {
    ctx.contentResolver.openInputStream(uri)?.use { entrada ->
        FileOutputStream(temp).use { saida -> entrada.copyTo(saida, IMPORT_BUFFER_BYTES) }
    } ?: throw IOException("Não foi possível ler o arquivo selecionado: $nome")
}
