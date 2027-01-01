package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import androidx.annotation.StringRes
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.PythonTtsSynthesizer
import com.jonjonesbr.audiobookgen.tts.textoFaladoDoSupertonic
import com.jonjonesbr.audiobookgen.tts.textoFaladoNoIdiomaDoLivro
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.LanguageDetector
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.TtsRate
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Resultado da geração de uma amostra de voz. [Pronta] traz o caminho do áudio para tocar;
 * [Falha] traz o texto de status já pronto para a UI mostrar (com o prefixo "⚠ " quando há).
 */
sealed class ResultadoAmostra {
    data class Pronta(val caminho: String) : ResultadoAmostra()
    data class Falha(val mensagem: String) : ResultadoAmostra()
}

/**
 * Nome do arquivo de cache de uma amostra sintetizada localmente. Mesmo formato de sempre:
 * `preview_<motor>_<hash da voz>_<hash do texto>.wav`.
 */
internal fun nomeArquivoCacheAmostra(prefixoMotor: String, voz: String, texto: String): String =
    "preview_${prefixoMotor}_${voz.hashCode()}_${texto.hashCode()}.wav"

/**
 * Recurso da mensagem de falha da amostra. Quase tudo cita só a voz escolhida; a mensagem de rede
 * vale só para o download do clipe do Kokoro, nunca para a síntese local nem para outro motor.
 */
@StringRes
internal fun recursoFalhaAmostra(motor: String, porRede: Boolean = false): Int =
    if (porRede && motor == "kokoro") R.string.preview_kokoro_falha else R.string.amostra_falha_voz

/** "⚠ <voz>: <motivo>". Nulo com o motivo [generico], que fala de arquivo e não diz nada sobre a voz. */
internal fun motivoDaFalhaDeAmostra(voz: String, motivo: String, generico: String): String? =
    if (motivo == generico) null else "⚠ $voz: $motivo"

/**
 * Gera a amostra de voz (prévia) para o motor indicado. Não toca áudio nem mexe no estado da
 * tela: quem chama decide o que mostrar e quando iniciar a reprodução.
 */
class AmostraVozUseCase(
    private val app: Application,
    private val pythonEngine: PythonEngineUseCase
) {

    companion object {
        /** `ritmo` é percentual (100 = normal) — motores Android TTS esperam um multiplicador. */
        private const val RITMO_BASE = 100f
        private const val TEXTO_AMOSTRA_PADRAO = "Hello! This is a sample text for the selected voice engine."
    }

    // Despacha entre 3 caminhos de síntese (android/onnx/python) — cada um com seu próprio
    // fluxo de cache+erro; separar em funções menores fragmentaria a leitura do dispatch geral.
    @Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount", "LongParameterList")
    suspend fun gerar(
        voz: String,
        ritmo: Int,
        motor: String,
        chaveGemini: String,
        texto: String = "",
        comparar: Boolean = false,
        /** Estilo de narração; só o caminho Python o aplica. */
        estilo: String = "padrao",
        /** Recusa no caminho Python se uma conversão começou enquanto a amostra esperava a vez. */
        recusarComConversao: Boolean = false,
        aoGerarTemporario: ((String) -> Unit)? = null,
        aplicarPronuncias: Boolean = true
    ): ResultadoAmostra {
        val velStr = TtsRate.fromRitmo(ritmo)

        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)

        if (motorEfetivo == "android") {
            val speed = ritmo / RITMO_BASE
            val textoAmostra = if (texto.isBlank()) {
                TEXTO_AMOSTRA_PADRAO
            } else {
                // Idioma do próprio texto da amostra (null se não der para saber): nunca o de outro livro.
                textoFaladoNoIdiomaDoLivro(app, texto, voz, LanguageDetector.idiomaParaVoz(texto))
            }
            val outFile = File(app.cacheDir, nomeArquivoCacheAmostra("android_$ritmo", voz, textoAmostra))
            val result: Result<File> = if (outFile.exists() && outFile.length() > 0) {
                Result.success(outFile)
            } else {
                com.jonjonesbr.audiobookgen.tts.AndroidTtsEngineCache.synthesize(
                    app, voz, textoAmostra, outFile, speed
                )
            }
            return if (result.isSuccess) {
                ResultadoAmostra.Pronta(outFile.absolutePath)
            } else {
                CrashLogWriter.log(result.exceptionOrNull(), "gerarAmostra", "voz=$voz")
                val motivo = motivoDaVozLocal(result.exceptionOrNull()?.message)
                ResultadoAmostra.Falha(falhaPeloMotivo(voz, "android", app.getString(motivo)))
            }
        }

        // Bug #8: ONNX preview usa o engine Kotlin nativo diretamente (mais robusto)
        if (motorEfetivo == "onnx") {
            // Supertonic sem modelo baixado: ouve o clipe pré-renderizado antes do download (Q5).
            // Sem clipe, ou com falha (404/rede), segue para a síntese local abaixo, como antes.
            // Estilos multilíngues (f1/m1) tocam o clipe no idioma do aparelho (pt/es/en).
            val idiomaPrevia = java.util.Locale.getDefault().language
            // Clipe embarcado primeiro só quando o pacote ainda não está baixado (ou para
            // vozes que sempre tocam clipe, ver usarClipeEmbarcadoPrimeiro); com pacote
            // pronto a síntese local preserva ritmo e texto do usuário.
            val pacotePronto = withContext(Dispatchers.IO) {
                VoiceCatalog.modeloProntoParaVoz(voz, app)
            }
            val clipe = (if (!comparar && VoiceCatalog.usarClipeEmbarcadoPrimeiro(voz, pacotePronto)) {
                clipeEmbarcado(voz, idiomaPrevia)
            } else {
                null
            }) ?: run {
                val clipeSemModelo = withContext(Dispatchers.IO) {
                    !comparar && VoiceCatalog.previewClipUrl(voz, idiomaPrevia) != null && !pacotePronto
                }
                if (clipeSemModelo) baixarClipePrevia(voz, idiomaPrevia) else null
            }
            if (clipe != null) return ResultadoAmostra.Pronta(clipe)

            val sintese: Result<String> = withContext(Dispatchers.IO) {
                val engine = com.jonjonesbr.audiobookgen.tts.OnnxTtsEngine(app)
                val textoAmostra = if (texto.isBlank()) {
                    TEXTO_AMOSTRA_PADRAO
                } else {
                    textoFaladoDoSupertonic(app, texto, voz, LanguageDetector.idiomaParaVoz(texto))
                }
                val outFile = File(app.cacheDir, nomeArquivoCacheAmostra("onnx_$ritmo", voz, textoAmostra))
                val result: Result<File> = if (outFile.exists() && outFile.length() > 0) {
                    Result.success(outFile)
                } else {
                    engine.synthesize(textoAmostra, voz, outFile, ritmo)
                }
                result.map { outFile.absolutePath }
            }
            return sintese.fold(
                onSuccess = { ResultadoAmostra.Pronta(it) },
                onFailure = { falhaDaVozLocal(voz, "onnx", it.message) }
            )
        }

        if (!comparar && motorEfetivo == "kokoro") {
            // Clipe embarcado toca antes de download ou síntese para Kokoro/MMS (sempre) e
            // para Piper só com pacote ainda não baixado (ver usarClipeEmbarcadoPrimeiro).
            val pacotePronto = withContext(Dispatchers.IO) {
                VoiceCatalog.modeloProntoParaVoz(voz, app)
            }
            val clipeAsset = if (VoiceCatalog.usarClipeEmbarcadoPrimeiro(voz, pacotePronto)) {
                clipeEmbarcado(voz)
            } else {
                null
            }
            if (clipeAsset != null) return ResultadoAmostra.Pronta(clipeAsset)
        }

        if (motorEfetivo == "kokoro" && (comparar || VoiceCatalog.previewClipUrl(voz) == null)) {
            // Vozes Piper/VITS (mesmo motor "kokoro") não têm clipe pré-renderizado: a amostra
            // é sintetizada localmente com o pacote já baixado (o seletor de vozes só libera o
            // ▶ depois do download).
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz selecionada."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.KokoroTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) {
                synthesizer.synthesize(sampleText, voz, ritmo)
            }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                falhaDaVozLocal(voz, "kokoro", synthesizer.ultimoErro())
            }
        }

        if (motorEfetivo == "kokoro") {
            // Preview do Kokoro NÃO exige o bundle de ~350MB: baixa só o clipe
            // pré-renderizado (poucos KB, HF) — o usuário ouve a voz antes de
            // comprometer o download (V6 T1.5).
            val caminho = baixarClipePrevia(voz)
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                registrarFalha("kokoro", voz, "download do clipe sem arquivo")
                ResultadoAmostra.Falha(mensagemFalha(voz, "kokoro", porRede = true))
            }
        }

        if (motorEfetivo == "pocket") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz Pocket TTS."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.PocketTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) {
                synthesizer.synthesize(sampleText, voz, ritmo)
            }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                falhaDaVozLocal(voz, "pocket", synthesizer.ultimoErro())
            }
        }

        if (motorEfetivo == "zonos") {
            // Sem comparação e sem o pacote baixado, toca o clipe embarcado (como o Kokoro); senão sintetiza.
            if (!comparar) {
                val pacotePronto = withContext(Dispatchers.IO) {
                    VoiceCatalog.modeloProntoParaVoz(voz, app)
                }
                val clipeAsset = if (VoiceCatalog.usarClipeEmbarcadoPrimeiro(voz, pacotePronto)) {
                    clipeEmbarcado(voz)
                } else {
                    null
                }
                if (clipeAsset != null) return ResultadoAmostra.Pronta(clipeAsset)
            }
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz ZONOS3-Mini."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.ZonosTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) ResultadoAmostra.Pronta(caminho)
            else falhaDaVozLocal(voz, "zonos", synthesizer.ultimoErro())
        }

        if (motorEfetivo == "pokka") {
            // Sem comparação e sem o pacote baixado, toca o clipe embarcado (como o ZONOS3); senão sintetiza.
            if (!comparar) {
                val pacotePronto = withContext(Dispatchers.IO) {
                    VoiceCatalog.modeloProntoParaVoz(voz, app)
                }
                val clipeAsset = if (VoiceCatalog.usarClipeEmbarcadoPrimeiro(voz, pacotePronto)) {
                    clipeEmbarcado(voz)
                } else {
                    null
                }
                if (clipeAsset != null) return ResultadoAmostra.Pronta(clipeAsset)
            }
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz Pokka."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.PokkaTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) ResultadoAmostra.Pronta(caminho)
            else falhaDaVozLocal(voz, "pokka", synthesizer.ultimoErro())
        }

        if (motorEfetivo == "moss") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz MOSS PT-BR."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.MossTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) ResultadoAmostra.Pronta(caminho)
            else falhaDaVozLocal(voz, "moss", synthesizer.ultimoErro())
        }

        if (motorEfetivo == "phonon") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz Phonon."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.PhononTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                falhaDaVozLocal(voz, "phonon", synthesizer.ultimoErro())
            }
        }

        if (motorEfetivo == "neutts") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: "Olá, esta é uma amostra da voz NeuTTS Mini 1."
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.NeuTtsTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                falhaDaVozLocal(voz, "neutts", synthesizer.ultimoErro())
            }
        }

        if (motorEfetivo == "openai") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: TEXTO_AMOSTRA_PADRAO
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                val erro = TtsErrorMapper.toUserMessageRes(synthesizer.ultimoErro().orEmpty())
                ResultadoAmostra.Falha(falhaPeloMotivo(voz, motorEfetivo, app.getString(erro)))
            }
        }

        if (motorEfetivo == "azure") {
            val sampleText = texto.ifBlank {
                VoiceCatalog.findAny(voz)?.let(VoiceCatalog::previewSampleText)
                    ?: TEXTO_AMOSTRA_PADRAO
            }
            val synthesizer = com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(sampleText, voz, ritmo) }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                val erro = TtsErrorMapper.toUserMessageRes(synthesizer.ultimoErro().orEmpty())
                ResultadoAmostra.Falha(falhaPeloMotivo(voz, motorEfetivo, app.getString(erro)))
            }
        }

        // Na comparação o ritmo é o escolhido: a ponte Python da ElevenLabs usaria o ritmo global.
        if (comparar && motorEfetivo == "elevenlabs") {
            val synthesizer = com.jonjonesbr.audiobookgen.tts.ElevenLabsTtsSynthesizer(app)
            val caminho = withContext(Dispatchers.IO) { synthesizer.synthesize(texto, voz, ritmo) }
            return if (caminho != null) {
                ResultadoAmostra.Pronta(caminho)
            } else {
                val erro = TtsErrorMapper.toUserMessageRes(synthesizer.ultimoErro().orEmpty())
                ResultadoAmostra.Falha(falhaPeloMotivo(voz, motorEfetivo, app.getString(erro)))
            }
        }

        // Mesma fila da síntese Python da leitura (rb-25): o caminho Python não aguenta duas chamadas em paralelo.
        val resultadoPython = PythonTtsSynthesizer.chamadaUnica.withLock {
            if (recusarComConversao && PythonEngineUseCase.conversaoAtiva()) {
                return ResultadoAmostra.Falha(app.getString(R.string.previa_inicio_conversao))
            }
            pythonEngine.gerarPreviewVoz(
                voz, velStr, motorEfetivo, chaveGemini, texto, estilo, aoGerarTemporario, aplicarPronuncias
            )
        }
        return when (val result = resultadoPython) {
            is PreviewResult.Success -> ResultadoAmostra.Pronta(result.caminho)
            is PreviewResult.Error -> ResultadoAmostra.Falha(falhaPeloMotivo(voz, motorEfetivo, result.mensagem))
        }
    }

    /** "⚠ " e a mensagem de falha que cita a voz escolhida. Sem id técnico: só se a voz não estiver no catálogo. */
    private fun mensagemFalha(voz: String, motor: String, porRede: Boolean = false): String =
        "⚠ " + app.getString(recursoFalhaAmostra(motor, porRede), nomeDaVoz(voz))

    private fun nomeDaVoz(voz: String): String = VoiceCatalog.findAny(voz)?.nomeExibido(app) ?: voz

    private fun falhaPeloMotivo(voz: String, motor: String, motivo: String): String =
        motivoDaFalhaDeAmostra(nomeDaVoz(voz), motivo, app.getString(R.string.erro_tts_generico))
            ?: mensagemFalha(voz, motor)

    private fun falhaDaVozLocal(voz: String, motor: String, erro: String?): ResultadoAmostra {
        registrarFalha(motor, voz, erro)
        return ResultadoAmostra.Falha(falhaPeloMotivo(voz, motor, app.getString(motivoDaVozLocal(erro))))
    }

    /** A causa técnica da falha vai para o log, nunca para a tela. */
    private fun registrarFalha(motor: String, voz: String, causa: String?) {
        CrashLogWriter.log(null, "gerarAmostra", "motor=$motor; voz=$voz; causa=${causa ?: "desconhecida"}")
    }

    /**
     * Baixa (ou reaproveita do cache) o clipe pré-renderizado de [voz] e devolve o caminho local.
     * Null se a voz não tem clipe ([VoiceCatalog.previewClipUrl]) ou o download falhou (404/rede);
     * quem chama cai no comportamento anterior. Usado pela prévia Kokoro e pela Supertonic sem modelo.
     * Clipes Supertonic embarcados em `assets/previas/` são copiados do APK, sem rede; o download
     * só acontece quando não há asset para a voz.
     */
    private suspend fun baixarClipePrevia(voz: String, idioma: String = "pt"): String? =
        withContext(Dispatchers.IO) {
            val url = VoiceCatalog.previewClipUrl(voz, idioma) ?: return@withContext null
            // Nome derivado do clipe (não do id da voz): es/en/pt da mesma voz não podem colidir no cache.
            val outFile = File(app.cacheDir, "preview_${url.substringAfterLast('/')}")
            if (!outFile.exists() || outFile.length() == 0L) {
                val copiadoDoAsset = copiarClipePrevia(VoiceCatalog.previewAssetName(voz, idioma), outFile)
                if (!copiadoDoAsset) {
                    val ok = kotlin.runCatching {
                        com.jonjonesbr.audiobookgen.tts.SupertonicAssetManager
                            .downloadFileWithResume(url, outFile) { }
                    }.isSuccess
                    if (!ok) outFile.delete()
                }
            }
            outFile.takeIf { it.exists() && it.length() > 0L }?.absolutePath
        }

    /**
     * Copia o clipe embarcado de [voz] (`assets/previas/`, nome dado por
     * [VoiceCatalog.previewAssetName]) para o cache e devolve o caminho. Null se a voz não tem
     * asset ou a cópia falhou. Sem rede e sem exigir o pacote baixado.
     */
    private suspend fun clipeEmbarcado(voz: String, idioma: String = "pt"): String? =
        withContext(Dispatchers.IO) {
            val nome = VoiceCatalog.previewAssetName(voz, idioma) ?: return@withContext null
            // Mesmo nome que baixarClipePrevia usa para o arquivo remoto: os dois caminhos compartilham o cache.
            val outFile = File(app.cacheDir, "preview_$nome")
            if (!outFile.exists() || outFile.length() == 0L) {
                if (!copiarClipePrevia(nome, outFile)) return@withContext null
            }
            outFile.takeIf { it.exists() && it.length() > 0L }?.absolutePath
        }

    /** Copia `assets/previas/<nomeAsset>` para [destino]. False se não há asset ou a cópia falhou. */
    private fun copiarClipePrevia(nomeAsset: String?, destino: File): Boolean {
        if (nomeAsset == null) return false
        val ok = kotlin.runCatching {
            app.assets.open("previas/$nomeAsset").use { entrada ->
                destino.outputStream().use { saida -> entrada.copyTo(saida) }
            }
        }.isSuccess
        if (!ok) destino.delete()
        return ok
    }
}
