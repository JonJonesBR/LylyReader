package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.util.PacoteVozes
import com.jonjonesbr.audiobookgen.util.ProgressoDownload
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Pacotes Piper/VITS publicados no catálogo oficial de modelos do sherpa-onnx. */
object PiperVitsModelManager {
    private const val TAG = "PiperVitsModelManager"
    private const val RELEASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
    /** Pacotes convertidos pelo projeto (vozes que o k2-fsa não publica). */
    private const val HF_PIPER_URL = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/piper"
    private const val MB = 1024L * 1024L
    private const val MAX_ARCHIVE_BYTES = 250L * MB
    private const val INTERVALO_PROGRESSO_MS = 100L
    private const val ESPEAK_MIN_FILES = 10

    data class Model(
        val id: String,
        val name: String,
        val quality: String,
        val archive: String,
        val onnx: String,
        /** Informação da licença dos dados de treinamento, não uma declaração sobre os pesos. */
        val licenseInfo: String,
        val attribution: String,
        val language: String = "pt-BR",
        val datasetName: String? = null,
        val expectedArchiveBytes: Long? = null,
        val noticeResource: Int? = null,
        /** SHA-256 do .tar.bz2 publicado (conferido em 2026-10-26); um arquivo diferente não chega ao motor nativo. */
        val sha256: String? = null,
        /** URL completa do .tar.bz2 quando o pacote não vem do release do k2-fsa; null usa [RELEASE_URL]. */
        val url: String? = null,
    ) {
        /** Tamanho decimal arredondado para cima; o progresso do download mostra os bytes reais. */
        val sizeMb: Int = expectedArchiveBytes?.let { ((it + 999_999L) / 1_000_000L).toInt() } ?: 90
    }

    val models = listOf(
        Model("piper-ptbr-cadu", "Cadu", "média", "vits-piper-pt_BR-cadu-medium", "pt_BR-cadu-medium.onnx",
            "MIT / CC0",
            "Piper Voices Cadu; dataset CC0. https://huggingface.co/rhasspy/piper-voices",
            sha256 = "aba78157d4b89acc17ddef15a70f4b2474f4c189d4de6035002ac7fec9d5d303"),
        Model("piper-ptbr-dii", "Dii", "alta", "vits-piper-pt_BR-dii-high", "pt_BR-dii-high.onnx",
            "CC BY-NC-SA 4.0",
            "Dii PT-BR · CC BY-NC-SA 4.0. https://huggingface.co/csukuangfj/vits-piper-pt_BR-dii-high",
            sha256 = "76bdf009bb29e69b12336de833d0d219ffa558f4281330eb141e4a0569c108a2"),
        Model("piper-ptbr-edresson", "Edresson", "baixa", "vits-piper-pt_BR-edresson-low", "pt_BR-edresson-low.onnx",
            "MIT / CC BY 4.0",
            "Piper Voices Edresson; corpus CC BY 4.0. https://huggingface.co/csukuangfj/vits-piper-pt_BR-edresson-low",
            sha256 = "670569e755cc48cda0a2f6a3ccba0698815566297069961edcd5f7daaf3d47a5"),
        Model("piper-ptbr-faber", "Faber", "média", "vits-piper-pt_BR-faber-medium", "pt_BR-faber-medium.onnx",
            "MIT / CC0",
            "Piper Voices Faber; dataset CC0. https://huggingface.co/rhasspy/piper-voices",
            sha256 = "7add3f923ad6bc25ca8a192805fd1a64d1b3893e4611c4a9719545a825039a83"),
        Model("piper-ptbr-jeff", "Jeff", "média", "vits-piper-pt_BR-jeff-medium", "pt_BR-jeff-medium.onnx",
            "MIT / CC0",
            "Piper Voices Jeff; dataset CC0. https://huggingface.co/rhasspy/piper-voices",
            sha256 = "da4c870fc7b20600c74261b3e1dd1c816da2ce063e18c46e1f2cd86dea88f3f0"),
        Model("piper-ptbr-miro", "Miro", "alta", "vits-piper-pt_BR-miro-high", "pt_BR-miro-high.onnx",
            "CC BY-NC-SA 4.0",
            "Miro PT-BR · CC BY-NC-SA 4.0. https://huggingface.co/TarcisoAmorim/piper-pt_BR-miro-high",
            sha256 = "7f30d1c3421362a60381807543aeafd7e1cd0acbcb92c349a29908526c6f4e6f"),
        Model(
            id = "piper-ptbr-razo",
            name = "Razo",
            quality = "média",
            archive = "vits-piper-pt_BR-razo-medium",
            onnx = "pt_BR-razo-medium.onnx",
            licenseInfo = "MIT",
            attribution = "Razo PT-BR (Forjal) · MIT; ajuste fino da voz Faber. " +
                "https://huggingface.co/Lucasllfs/Razo-piper-voice",
            expectedArchiveBytes = 67_189_235L,
            sha256 = "35871e4c78626e9c9f7b4ed42e0a7f1fd7c06727e29cf87278ce2aaf1c26dd38",
            url = "$HF_PIPER_URL/vits-piper-pt_BR-razo-medium.tar.bz2",
        ),
        Model(
            id = "piper-ptbr-helena",
            name = "Helena",
            quality = "média",
            archive = "vits-piper-pt_BR-helena-medium",
            onnx = "pt_BR-helena-medium.onnx",
            licenseInfo = "MIT",
            attribution = "Helena PT-BR · MIT. " +
                "https://huggingface.co/brunodbarros/piper-tts-pt_BR-helena-medium",
            expectedArchiveBytes = 67_097_513L,
            sha256 = "0bd50f1c78b0e32152e7aafed52bdff074fe1f29db593c06775f8186bc386aa7",
            url = "$HF_PIPER_URL/vits-piper-pt_BR-helena-medium.tar.bz2",
        ),
        Model(
            id = "piper-enus-ljspeech-medium",
            name = "Laura",
            quality = "medium",
            archive = "vits-piper-en_US-ljspeech-medium",
            onnx = "en_US-ljspeech-medium.onnx",
            licenseInfo = "Model repository MIT · public-domain dataset (LJSpeech)",
            attribution = "Piper en_US-ljspeech-medium; the model repository is MIT-licensed and its card lists LJSpeech as public domain. https://huggingface.co/rhasspy/piper-voices/blob/v1.0.0/en/en_US/ljspeech/medium/MODEL_CARD",
            language = "en-US",
            datasetName = "LJSpeech",
            expectedArchiveBytes = 67_169_893L,
            noticeResource = com.jonjonesbr.audiobookgen.R.string.piper_license_notice_public_domain,
            sha256 = "3dfb4b759d8be032a4903a9538d128b0fda2a06ab1de6cbc2d93a97e2dd83dba",
        ),
        Model(
            id = "piper-enus-norman-medium",
            name = "Norman",
            quality = "medium",
            archive = "vits-piper-en_US-norman-medium",
            onnx = "en_US-norman-medium.onnx",
            licenseInfo = "Model repository MIT · public-domain dataset (LibriVox)",
            attribution = "Piper en_US-norman-medium; the model repository is MIT-licensed and its card lists LibriVox recordings as public domain. https://huggingface.co/rhasspy/piper-voices/blob/v1.0.0/en/en_US/norman/medium/MODEL_CARD",
            language = "en-US",
            datasetName = "LibriVox",
            expectedArchiveBytes = 67_203_672L,
            noticeResource = com.jonjonesbr.audiobookgen.R.string.piper_license_notice_public_domain,
            sha256 = "1f32065d480abe9abc7c7f91442125d0b34c1cc065d1e600466cac408eabf3b8",
        ),
        Model(
            id = "piper-esmx-claude-high",
            name = "Claude",
            quality = "high",
            archive = "vits-piper-es_MX-claude-high",
            onnx = "es_MX-claude-high.onnx",
            licenseInfo = "Model repository MIT · dataset Apache-2.0",
            attribution = "Piper es_MX-claude-high; the model repository is MIT-licensed and its card lists the Piper-TTS-Spanish dataset under Apache-2.0. https://huggingface.co/rhasspy/piper-voices/blob/v1.0.0/es/es_MX/claude/high/MODEL_CARD",
            language = "es-MX",
            datasetName = "Piper-TTS-Spanish",
            expectedArchiveBytes = 67_207_890L,
            noticeResource = com.jonjonesbr.audiobookgen.R.string.piper_license_notice_apache,
            sha256 = "ec33fb689c248fe64810aab564cba97babf0f506672cfd404928d46e751a4721",
        ),
    )

    fun pacotes(): List<PacoteVozes> = models.map { model ->
        val voice = VoiceOption(
            id = "${model.id}::${if (model.language.startsWith("pt", ignoreCase = true)) "main-pt" else "main"}",
            name = model.name,
            language = model.language,
            isMale = false,
            engine = "kokoro",
            description = "Piper · Sherpa-ONNX offline · ${model.licenseInfo}",
            generoConhecido = false
        )
        PacoteVozes(
            id = model.id,
            engine = "kokoro",
            nomeExibicao = "${model.name} · Piper · ${model.language}",
            tamanhoDownloadMb = model.sizeMb,
            vozes = listOf(voice),
            isPronto = { context -> isReady(context, model.id) },
            tamanhoOcupadoBytes = { context -> tamanhoOcupado(context, model.id) },
            download = { context, progresso -> download(context, model.id, progresso) },
            delete = { context -> delete(context, model.id) }
        )
    }

    /** URL de download do pacote: a própria do modelo, ou o release do k2-fsa. */
    fun urlDoPacote(model: Model): String = model.url ?: "$RELEASE_URL/${model.archive}.tar.bz2"

    fun licenseNotice(model: Model, context: Context? = null): String {
        if (context != null && model.noticeResource != null && model.datasetName != null) {
            return context.getString(model.noticeResource, model.datasetName)
        }
        return when (model.licenseInfo) {
        "CC BY-NC-SA 4.0" -> "CC BY-NC-SA 4.0 · uso não comercial, atribuição e mesma licença"
        "MIT / CC BY 4.0" -> "MIT · corpus CC BY 4.0 com atribuição"
        else -> model.licenseInfo
        }
    }
    fun isReady(context: Context, packId: String): Boolean {
        val model = models.firstOrNull { it.id == packId } ?: return false
        val dir = dirBundle(context, model.id)
        val manifest = BYOMManager.lerManifesto(dir) ?: return false
        return manifest.arquitetura == "vits" &&
            manifest.vozes.singleOrNull()?.idOriginal == "main" &&
            BYOMManager.validarConteudo(dir, manifest) == null &&
            File(dir, "espeak-ng-data").list()?.size?.let { it >= ESPEAK_MIN_FILES } == true
    }

    fun tamanhoOcupado(context: Context, packId: String): Long {
        val dir = dirBundle(context, packId)
        return if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    fun delete(context: Context, packId: String) {
        dirBundle(context, packId).deleteRecursively()
        File(context.filesDir, "$packId.tar.bz2").delete()
        File(context.filesDir, "$packId.tar.bz2.part").delete()
        BYOMManager.invalidarCachePacote(packId)
    }

    suspend fun download(context: Context, packId: String, onProgress: ProgressoDownload) =
        withContext(Dispatchers.IO) {
            val model = models.firstOrNull { it.id == packId }
                ?: throw IOException("Pacote Piper desconhecido: $packId")
            val archive = File(context.filesDir, "${model.id}.tar.bz2")
            val staging = File(context.cacheDir, "${model.id}-staging")
            val destination = dirBundle(context, model.id)
            try {
                staging.deleteRecursively()
                destination.deleteRecursively()
                val url = urlDoPacote(model)
                val total = SupertonicAssetManager.probeFileSize(url)
                if (total <= 0L || total > MAX_ARCHIVE_BYTES) {
                    throw IOException("Tamanho de pacote Piper inválido (${total / MB} MB).")
                }
                onProgress("Baixando ${model.name} (Piper)", 0f, 0L, total)
                var downloaded = File(archive.parentFile, "${archive.name}.part").let { if (it.exists()) it.length() else 0L }
                var lastProgress = 0L
                SupertonicAssetManager.downloadFileWithResume(url, archive) { bytes ->
                    downloaded += bytes
                    val now = System.currentTimeMillis()
                    if (now - lastProgress > INTERVALO_PROGRESSO_MS) {
                        onProgress("Baixando ${model.name} (Piper)", (downloaded.toFloat() / total).coerceIn(0f, 1f), downloaded, total)
                        lastProgress = now
                    }
                }
                if (archive.length() != total) throw IOException("Download Piper incompleto.")
                // O tamanho bate mas o conteúdo pode estar corrompido ou ter mudado no servidor:
                // confere antes de extrair.
                model.sha256?.let { esperado ->
                    val real = sha256Hex(archive)
                    if (!real.equals(esperado, ignoreCase = true)) {
                        Log.e(TAG, "sha256 do pacote ${model.id} não confere: esperado=$esperado real=$real")
                        throw IOException("O pacote ${model.name} chegou corrompido. Tente baixar de novo.")
                    }
                }
                com.jonjonesbr.audiobookgen.util.PythonInicio.garantir(context)
                val python = Python.getInstance().getModule("piper_archive")
                python.callAttr("extract_piper_tar_bz2", archive.absolutePath, staging.absolutePath, model.onnx)

                val manifest = JSONObject().apply {
                    put("arquitetura", "vits")
                    put("nome", "${model.name} (Piper ${model.language})")
                    put("atribuicao", model.attribution)
                    put("vozes", org.json.JSONArray().put(JSONObject().apply {
                        put("id", "main")
                        put("nome", model.name)
                        put("idioma", model.language)
                        put("sid", 0)
                    }))
                }
                File(staging, "manifesto.json").writeText(manifest.toString(), Charsets.UTF_8)
                val parsed = BYOMManager.lerManifesto(staging)
                    ?: throw IOException("Manifesto do pacote ${model.name} inválido.")
                BYOMManager.validarConteudo(staging, parsed)?.let { throw IOException("Pacote ${model.name} incompleto: $it") }
                if (File(staging, "espeak-ng-data").list()?.size?.let { it >= ESPEAK_MIN_FILES } != true) {
                    throw IOException("Dados espeak-ng incompletos no pacote ${model.name}.")
                }
                destination.parentFile?.mkdirs()
                if (!staging.renameTo(destination)) staging.copyRecursively(destination, overwrite = true)
                if (!isReady(context, model.id)) throw IOException("Pacote ${model.name} falhou na verificação final.")
                BYOMManager.rehidratarPacote(context, model.id)
                archive.delete()
                onProgress("Pronto", 1f, total, total)
            } catch (error: Exception) {
                destination.deleteRecursively()
                staging.deleteRecursively()
                archive.delete()
                Log.e(TAG, "Falha no download Piper ${model.name}: ${error.message}", error)
                throw error
            }
        }

    private fun dirBundle(context: Context, packId: String): File =
        File(BYOMManager.dirImportados(context), packId)
}
