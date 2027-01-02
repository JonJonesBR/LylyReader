package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.MotorParagrafoPython
import com.jonjonesbr.audiobookgen.domain.PronunciationDictionary
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.SinteseResult
import com.jonjonesbr.audiobookgen.util.SynthesisWakeLock
import com.jonjonesbr.audiobookgen.util.TtsRate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Costura entre os dois caminhos de síntese de voz (ONNX on-device vs Edge/Gemini via Python) —
 * introduzida na Fase 2 da refatoração para eliminar o `if (motorEfetivo == "onnx") ... else ...`
 * que estava duplicado em [com.jonjonesbr.audiobookgen.service.GuidedPlayerManager] (em `play()`
 * e `prefetch()`).
 */
/** Resultado por chamada de síntese, sem depender de estado compartilhado entre coroutines. */
sealed class ResultadoSintese {
    data class Sucesso(val caminho: String) : ResultadoSintese()
    data class Falha(val motivo: String?) : ResultadoSintese()
}

interface TtsSynthesizer {
    /** Sintetiza (ou reaproveita do cache) e retorna o caminho do áudio, ou null em falha. */
    suspend fun synthesize(texto: String, voz: String, ritmo: Int): String?

    /** Motivo da última falha (diagnóstico) — null se a última tentativa teve sucesso. */
    fun ultimoErro(): String? = null

    /**
     * Sintetiza devolvendo o caminho ou o motivo de falha desta chamada específica, evitando corrida
     * em [ultimoErro] quando várias sínteses rodam em paralelo.
     */
    suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
        val caminho = synthesize(texto, voz, ritmo)
        return if (caminho != null) ResultadoSintese.Sucesso(caminho) else ResultadoSintese.Falha(ultimoErro())
    }

    companion object {
        /**
         * Costura só dos testes instrumentados (rb-46): eles põem aqui uma voz falsa, que [para] devolve no lugar da
         * voz real. Nulo no app, então nada muda para o usuário.
         */
        @Volatile internal var substitutoParaTestes: ((motorEfetivo: String) -> TtsSynthesizer)? = null

        /**
         * Escolhe a implementação certa para [motorEfetivo] ("onnx", "android" ou o motor Python).
         * Com [caminhoDoLivro], o dicionário é o global mais o do livro (o do livro vence); sem ele, só o global.
         * O dicionário do livro é lido a cada trecho, então uma edição feita no meio da leitura vale logo.
         */
        fun para(
            motorEfetivo: String,
            context: Context,
            pythonUseCase: PythonEngineUseCase,
            caminhoDoLivro: String? = null,
            onnxEngine: () -> OnnxTtsEngine
        ): TtsSynthesizer {
            substitutoParaTestes?.let { return it(motorEfetivo) }
            val semNotas = motorSemNotas(motorEfetivo, context, pythonUseCase, onnxEngine, previaPronuncia = false)
            val doLivro by lazy { com.jonjonesbr.audiobookgen.data.PronunciationBookStore.doApp(context) }
            val comPronuncia = PronunciationSynthesizer(semNotas) {
                com.jonjonesbr.audiobookgen.domain.DicionarioDoLivro.efetivo(
                    com.jonjonesbr.audiobookgen.data.PronunciationStore.get(context),
                    doLivro.load(caminhoDoLivro.orEmpty())
                )
            }
            return comCpuAcordada(context, comPronuncia)
        }

        /** A prévia já traz o rascunho aplicado. Não passar pelo dicionário salvo novamente. */
        fun paraPreviaPronuncia(
            motorEfetivo: String,
            context: Context,
            pythonUseCase: PythonEngineUseCase,
        ): TtsSynthesizer {
            substitutoParaTestes?.let { return it(motorEfetivo) }
            val motor = motorSemNotas(motorEfetivo, context, pythonUseCase, { OnnxTtsEngine(context) }, true)
            return comCpuAcordada(context, PronunciationSynthesizer(motor) { PronunciationDictionary.EMPTY })
        }

        private fun motorSemNotas(
            motorEfetivo: String,
            context: Context,
            pythonUseCase: PythonEngineUseCase,
            onnxEngine: () -> OnnxTtsEngine,
            previaPronuncia: Boolean,
        ): TtsSynthesizer {
            val doMotor = when (MotorTts.deId(motorEfetivo)) {
                MotorTts.ONNX -> OnnxTtsSynthesizer(context, onnxEngine)
                MotorTts.KOKORO -> KokoroTtsSynthesizer(context)
                MotorTts.POCKET -> PocketTtsSynthesizer(context)
                MotorTts.PHONON -> PhononTtsSynthesizer(context)
                MotorTts.MOSS -> MossTtsSynthesizer(context)
                MotorTts.ZONOS -> ZonosTtsSynthesizer(context)
                MotorTts.POKKA -> PokkaTtsSynthesizer(context)
                MotorTts.NEUTTS -> NeuTtsTtsSynthesizer(context)
                MotorTts.ANDROID -> AndroidTtsSynthesizer(context)
                MotorTts.ELEVENLABS -> ElevenLabsTtsSynthesizer(context)
                MotorTts.OPENAI -> OpenAiCompatibleTtsSynthesizer(context)
                MotorTts.AZURE -> AzureSpeechTtsSynthesizer(context)
                else -> PythonTtsSynthesizer(
                    pythonUseCase,
                    MotorParagrafoPython(motorEfetivo, SecurePreferences.getGeminiKeys(context), previaPronuncia)
                )
            }
            return SinteseSemNotasRodape(doMotor) {
                com.jonjonesbr.audiobookgen.data.AppPrefs(context).pularNotasRodapeNaFala
            }
        }

        /** Segura a CPU acordada durante cada síntese (ver [SinteseComCpuAcordada]). */
        private fun comCpuAcordada(context: Context, sintetizador: TtsSynthesizer): TtsSynthesizer {
            val app = context.applicationContext ?: context
            return SinteseComCpuAcordada(
                sintetizador,
                segurar = { SynthesisWakeLock.acquire(app) },
                soltar = { SynthesisWakeLock.release() }
            )
        }
    }
}

/** Síntese Kokoro on-device (Sherpa-ONNX, processo isolado :sherpa), com cache compartilhado. */
class KokoroTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    // Engine próprio (padrão ElevenLabsTtsSynthesizer): com allowIsolatedProcessDelegation=true
    // ele delega ao processo :sherpa — a sessão ORT real vive no serviço.
    private val engine = KokoroTtsEngine(context)
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var mensagemErro: String? = null
        // Vozes Piper, Paradee, Tiny-Voca e KittenTTS 2 (motor "kokoro"): travessão/hífen no início
        // abre o áudio com vazio e um som avulso — mesma limpeza que o Pocket usa. Kokoro não tira travessão.
        val piper = voz.startsWith("piper-") || ParadeeVozes.ehParadee(voz) ||
            TinyVocaVozes.ehTinyVoca(voz) || KittenVozes.ehKitten(voz)
        // A tela mostra o texto do autor ("Dr.", "R$ 15"): a voz fala o normalizado, no idioma da própria voz.
        val textoFinal = withContext(Dispatchers.IO) {
            val idioma = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            textoParaFala(texto, idioma, numerosSoltos = false, semTravessoes = piper) { t, id, numeros, travessoes ->
                normalizarViaPython(context, t, id, numeros, travessoes)
            }
        }
        val acabamento = AcabamentoAudio.modoNaLeitura()
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoFinal, acabamento) { temporary ->
            if (piper && textoFinal.none { it.isLetterOrDigit() }) {
                temporary.writeBytes(SilentWav.bytes(SILENCIO_MS))
                return@getOrSynthesize true
            }
            engine.synthesize(textoFinal, voz, temporary, ritmo).fold(
                onSuccess = { true },
                onFailure = { erro -> mensagemErro = erro.message; false }
            )
        }
        return if (cached != null) {
            ultimoErro = null
            cached.absolutePath
        } else {
            ultimoErro = mensagemErro ?: "falha ao sintetizar áudio válido"
            Log.e(TAG, "Kokoro synthesis error: ${ultimoErro}")
            null
        }
    }

    private companion object {
        const val TAG = "KokoroTtsSynthesizer"
        const val SILENCIO_MS = 400
    }
}

/** Síntese Pocket TTS local; guided reading and audiobook generation share the same cache. */
class PocketTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = PocketTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        // O tokenizador do Pocket não lê dígitos: expande números/símbolos como a conversão de
        // audiobook já faz (text_normalizer.py), pois a leitura guiada mandava o texto cru.
        val textoNormalizado = withContext(Dispatchers.IO) {
            normalizarParaPocket(texto, voz) { t, idioma ->
                normalizarViaPython(context, t, idioma, numerosSoltos = true, semTravessoes = true)
            }
        }
        val acabamento = AcabamentoAudio.modoNaLeitura()
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoNormalizado, acabamento) { temporary ->
            engine.synthesize(textoNormalizado, voz, temporary).fold(
                onSuccess = { true },
                onFailure = { error -> synthesisError = error.message; false }
            )
        }
        return if (cached != null) {
            lastError = null
            cached.absolutePath
        } else {
            lastError = synthesisError ?: "falha ao sintetizar áudio válido"
            Log.e(TAG, "Pocket synthesis error: $lastError")
            null
        }
    }

    private companion object {
        const val TAG = "PocketTtsSynthesizer"
    }
}

/** Síntese Phonon 40M local (processo :phonon); leitura guiada e audiobook compartilham o mesmo cache. */
class PhononTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = PhononTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        // Mesma limpeza do audiobook (travessão no início do parágrafo abre o áudio com um som avulso).
        val textoNormalizado = withContext(Dispatchers.IO) {
            val idioma = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            val limpo = normalizarViaPython(context, texto, idioma, numerosSoltos = false, semTravessoes = true)
            if (limpo.isBlank() && texto.any { it.isLetterOrDigit() }) texto else limpo
        }
        val acabamento = AcabamentoAudio.modoNaLeitura()
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoNormalizado, acabamento) { temporary ->
            engine.synthesize(textoNormalizado, voz, temporary).fold(
                onSuccess = { true },
                onFailure = { error -> synthesisError = error.message; false }
            )
        }
        return if (cached != null) {
            lastError = null
            cached.absolutePath
        } else {
            lastError = synthesisError ?: "falha ao sintetizar áudio válido"
            Log.e(TAG, "Phonon synthesis error: $lastError")
            null
        }
    }

    private companion object {
        const val TAG = "PhononTtsSynthesizer"
    }
}

/** Síntese MOSS Nano PT-BR no processo isolado :moss. */
class MossTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = MossTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        val normalized = withContext(Dispatchers.IO) {
            val lang = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            val cleaned = normalizarViaPython(context, texto, lang, numerosSoltos = false, semTravessoes = true)
            if (cleaned.isBlank() && texto.any { it.isLetterOrDigit() }) texto else cleaned
        }
        val cached = TtsChunkCache.getOrSynthesize(
            context, voz, ritmo, normalized, AcabamentoAudio.modoNaLeitura()
        ) { temporary ->
            engine.synthesize(normalized, voz, temporary).fold(
                onSuccess = { true }, onFailure = { error -> synthesisError = error.message; false }
            )
        }
        if (cached != null) { lastError = null; return cached.absolutePath }
        lastError = synthesisError ?: "falha ao sintetizar áudio válido"
        Log.e("MossTtsSynthesizer", "MOSS synthesis error: $lastError")
        return null
    }
}

/** Síntese ZONOS3-Mini no processo isolado :zonos. Mesmo caminho do MOSS: números ficam com o motor. */
class ZonosTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = ZonosTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        val normalized = withContext(Dispatchers.IO) {
            val lang = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            val cleaned = normalizarViaPython(context, texto, lang, numerosSoltos = false, semTravessoes = true)
            if (cleaned.isBlank() && texto.any { it.isLetterOrDigit() }) texto else cleaned
        }
        val cached = TtsChunkCache.getOrSynthesize(
            context, voz, ritmo, normalized, AcabamentoAudio.modoNaLeitura()
        ) { temporary ->
            engine.synthesize(normalized, voz, temporary).fold(
                onSuccess = { true }, onFailure = { error -> synthesisError = error.message; false }
            )
        }
        if (cached != null) { lastError = null; return cached.absolutePath }
        lastError = synthesisError ?: "falha ao sintetizar áudio válido"
        Log.e("ZonosTtsSynthesizer", "ZONOS3-Mini synthesis error: $lastError")
        return null
    }
}

/** Síntese Pokka no processo isolado :pokka. Mesmo caminho do ZONOS3: números ficam com o motor. */
class PokkaTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = PokkaTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        val normalized = withContext(Dispatchers.IO) {
            val lang = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            val cleaned = normalizarViaPython(context, texto, lang, numerosSoltos = false, semTravessoes = true)
            if (cleaned.isBlank() && texto.any { it.isLetterOrDigit() }) texto else cleaned
        }
        val cached = TtsChunkCache.getOrSynthesize(
            context, voz, ritmo, normalized, AcabamentoAudio.modoNaLeitura()
        ) { temporary ->
            engine.synthesize(normalized, voz, temporary).fold(
                onSuccess = { true }, onFailure = { error -> synthesisError = error.message; false }
            )
        }
        if (cached != null) { lastError = null; return cached.absolutePath }
        lastError = synthesisError ?: "falha ao sintetizar áudio válido"
        Log.e("PokkaTtsSynthesizer", "Pokka synthesis error: $lastError")
        return null
    }
}

/** Síntese NeuTTS Mini 1 no processo isolado `:neutts`, preservando tempos palavra a palavra. */
class NeuTtsTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    private val engine = NeuTtsTtsEngine(context)
    @Volatile private var lastError: String? = null

    override fun ultimoErro(): String? = lastError

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var synthesisError: String? = null
        val normalized = withContext(Dispatchers.IO) {
            val lang = com.jonjonesbr.audiobookgen.util.VoiceCatalog.findAny(voz)?.language ?: "pt-BR"
            val cleaned = normalizarViaPython(context, texto, lang, numerosSoltos = false, semTravessoes = true)
            if (cleaned.isBlank() && texto.any { it.isLetterOrDigit() }) texto else cleaned
        }
        // Usa só equalização de volume (sem aparar bordas) para manter os tempos palavra a palavra exatos.
        val cached = TtsChunkCache.getOrSynthesize(
            context, voz, ritmo, normalized, AcabamentoAudio.Modo.VOLUME
        ) { temporary ->
            engine.synthesize(normalized, voz, temporary).fold(
                onSuccess = { true }, onFailure = { error -> synthesisError = error.message; false }
            )
        }
        if (cached != null) { lastError = null; return cached.absolutePath }
        lastError = synthesisError ?: "falha ao sintetizar áudio válido"
        Log.e("NeuTtsTtsSynthesizer", "NeuTTS synthesis error: $lastError")
        return null
    }
}

/**
 * Normaliza para fala: prosa simples passa por [NormalizacaoRapida] (sem acordar o Python);
 * casos com números, abreviações, siglas ou símbolos seguem para `text_normalizer.py` (Chaquopy).
 */
internal fun normalizarViaPython(
    context: Context,
    texto: String,
    idioma: String,
    numerosSoltos: Boolean,
    semTravessoes: Boolean
): String {
    NormalizacaoRapida.tentarNormalizar(texto, semTravessoes, idioma)?.let { return it }
    return try {
        com.jonjonesbr.audiobookgen.util.PythonInicio.garantir(context)
        Python.getInstance().getModule("text_normalizer")
            .callAttr("normalizar", texto, idioma, numerosSoltos, semTravessoes).toString()
    } catch (erro: Exception) {
        Log.w("TtsSynthesizer", "Normalização Python falhou; usando o texto original", erro)
        texto
    }
}

/**
 * Texto que a voz fala: [normalizar] escreve números e abreviações por extenso. Vazio vindo do normalizador
 * de um texto com letras cai no original, para nunca sintetizar silêncio por engano. Função pura: o
 * normalizador real (Python) entra por [normalizar].
 */
internal fun textoParaFala(
    texto: String,
    idioma: String,
    numerosSoltos: Boolean,
    semTravessoes: Boolean,
    normalizar: (texto: String, idioma: String, numerosSoltos: Boolean, semTravessoes: Boolean) -> String
): String {
    val resultado = normalizar(texto, idioma, numerosSoltos, semTravessoes)
    return if (resultado.isBlank() && texto.any { it.isLetterOrDigit() }) texto else resultado
}

/** Idiomas do livro que o normalizador conhece (ver text_normalizer.py). */
private val IDIOMAS_DO_LIVRO = setOf("pt", "en", "es")

/**
 * Idioma que a síntese do aparelho e da ElevenLabs usa para normalizar o texto. Ordem: o locale no nome da voz
 * Android (se houver; fora de pt/en/es vale "en", como no Python); senão o do livro; senão o do aparelho.
 * Função pura, para o teste; o Python confere a mesma ordem em tts.idioma_da_fala.
 */
internal fun idiomaDaFala(voz: String, idiomaDoLivro: String?, idiomaDoAparelho: String): String {
    val nome = AndroidVoiceId.decode(voz)?.second.orEmpty()
    val localeDaVoz = REGEX_LOCALE_NO_NOME.find(nome)?.groupValues?.get(1)?.lowercase()
    return when {
        localeDaVoz != null -> if (localeDaVoz in IDIOMAS_DO_LIVRO) localeDaVoz else "en"
        idiomaDoLivro != null -> idiomaDoLivro
        else -> idiomaDoAparelho
    }
}

// Locale no começo do nome da voz Android: "pt-BR-language", "en_us-x-local".
private val REGEX_LOCALE_NO_NOME = Regex("^([a-zA-Z]{2})[-_]")

/**
 * Texto falado pelas vozes do aparelho e da ElevenLabs, que leem mal "Dr." e "R$" (a tela mostra o texto do autor).
 * Usa o idioma do livro (ver [idiomaDaFala]). A chave do cache de áudio tem de usar este mesmo texto.
 */
internal suspend fun textoFaladoNoIdiomaDoLivro(
    context: Context,
    texto: String,
    voz: String,
    idiomaDoLivro: String? = VocabularioDoLivro.idioma
): String =
    withContext(Dispatchers.IO) {
        val idioma = idiomaDaFala(voz, idiomaDoLivro, java.util.Locale.getDefault().toLanguageTag())
        textoParaFala(texto, idioma, numerosSoltos = false, semTravessoes = false) { t, id, numeros, travessoes ->
            normalizarViaPython(context, t, id, numeros, travessoes)
        }
    }

/**
 * Texto falado pelo Supertonic, que também lê mal dígitos soltos ("99", "500", "10h30"): números por extenso, no
 * idioma do livro, como no audiobook (sem ele, o do próprio trecho; mesmo normalizador do Pocket).
 */
internal suspend fun textoFaladoDoSupertonic(
    context: Context,
    texto: String,
    voz: String,
    idiomaDoLivro: String? = VocabularioDoLivro.idioma
): String =
    withContext(Dispatchers.IO) {
        val idioma = if (voz.endsWith("-pt", ignoreCase = true)) "pt-BR"
        else idiomaDoLivro ?: com.jonjonesbr.audiobookgen.util.LanguageDetector.detectLanguage(texto)
        textoParaFala(texto, idioma, numerosSoltos = true, semTravessoes = false) { t, id, numeros, travessoes ->
            normalizarViaPython(context, t, id, numeros, travessoes)
        }
    }

/**
 * Normaliza [texto] para o idioma da voz Pocket [voz] (padrão pt-BR). Se o normalizador devolver
 * vazio, mantém o texto original para nunca sintetizar silêncio por engano. Função pura: o
 * normalizador real (Python) entra por [normalizar].
 */
internal fun normalizarParaPocket(
    texto: String,
    voz: String,
    normalizar: (texto: String, idioma: String) -> String
): String {
    val idioma = PocketTtsModelManager.specForVoice(voz)?.languageTag ?: "pt-BR"
    val resultado = normalizar(texto, idioma)
    // Vazio vindo do normalizador: se o original tem letras/dígitos, mantém-no (nunca sintetizar
    // silêncio por engano); se era só símbolos ("***"), fica vazio e o motor entrega silêncio.
    return if (resultado.isBlank() && texto.any { it.isLetterOrDigit() }) texto else resultado
}

class OnnxTtsSynthesizer(
    private val context: Context,
    private val engine: () -> OnnxTtsEngine
) : TtsSynthesizer {
    private val TAG = "OnnxTtsSynthesizer"
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        var mensagemErro: String? = null
        val textoFalado = textoFaladoDoSupertonic(context, texto, voz)
        val acabamento = AcabamentoAudio.modoNaLeitura()
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoFalado, acabamento) { temporary ->
            engine().synthesize(textoFalado, voz, temporary, ritmo).fold(
                onSuccess = { true },
                onFailure = { erro -> mensagemErro = erro.message; false }
            )
        }
        return if (cached != null) {
            ultimoErro = null
            cached.absolutePath
        } else {
            ultimoErro = mensagemErro ?: "falha ao sintetizar áudio válido"
            Log.e(TAG, "ONNX synthesis error: ${ultimoErro}")
            null
        }
    }
}

/** Síntese via API oficial da ElevenLabs (chave própria do usuário), com cache compartilhado. */
class ElevenLabsTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    companion object {
        private const val TAG = "ElevenLabsTtsSynthesizer"
        private const val PREFIXO_VOZ = "elevenlabs-"
    }
    private val engine = ElevenLabsTtsEngine()
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
        (sintetizarComErro(texto, voz, ritmo) as? ResultadoSintese.Sucesso)?.caminho

    override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
        val vozReal = voz.removePrefix(PREFIXO_VOZ)
        var mensagemErro: String? = null
        val textoFalado = textoFaladoNoIdiomaDoLivro(context, texto, voz)
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoFalado) { temporary ->
            val apiKey = SecurePreferences.getElevenLabsKey(context)
            engine.synthesizeSync(textoFalado, vozReal, apiKey, ritmo, temporary).fold(
                onSuccess = { true },
                onFailure = { erro -> mensagemErro = erro.message; false }
            )
        }
        return if (cached != null) {
            ultimoErro = null
            ResultadoSintese.Sucesso(cached.absolutePath)
        } else {
            val motivo = mensagemErro ?: "falha ao sintetizar áudio válido"
            ultimoErro = motivo
            Log.e(TAG, "ElevenLabs synthesis error: $motivo")
            ResultadoSintese.Falha(motivo)
        }
    }
}

/** Síntese via endpoint compatível com OpenAI (`/v1/audio/speech`), com cache compartilhado. */
class OpenAiCompatibleTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    companion object {
        private const val TAG = "OpenAiTtsSynthesizer"
    }
    private val engine = OpenAiCompatibleTtsEngine()
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
        (sintetizarComErro(texto, voz, ritmo) as? ResultadoSintese.Sucesso)?.caminho

    override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
        var mensagemErro: String? = null
        val textoFalado = textoFaladoNoIdiomaDoLivro(context, texto, voz)
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoFalado) { temporary ->
            val prefs = com.jonjonesbr.audiobookgen.data.AppPrefs(context)
            val config = OpenAiTtsConfig(
                baseUrl = prefs.openAiTtsUrl,
                apiKey = SecurePreferences.getOpenAiTtsKey(context),
                model = prefs.openAiTtsModel,
                instructions = prefs.openAiTtsInstructions
            )
            engine.synthesizeSync(textoFalado, voz, config, ritmo, temporary).fold(
                onSuccess = { true },
                onFailure = { erro -> mensagemErro = erro.message; false }
            )
        }
        return if (cached != null) {
            ultimoErro = null
            ResultadoSintese.Sucesso(cached.absolutePath)
        } else {
            val motivo = mensagemErro ?: "falha ao sintetizar áudio válido"
            ultimoErro = motivo
            Log.e(TAG, "OpenAI-compatible synthesis error: $motivo")
            ResultadoSintese.Falha(motivo)
        }
    }
}

/** Síntese via Azure Speech (BYOK, chave própria + região), com cache compartilhado. */
class AzureSpeechTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    companion object {
        private const val TAG = "AzureSpeechSynthesizer"
    }
    private val engine = AzureSpeechTtsEngine()
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
        (sintetizarComErro(texto, voz, ritmo) as? ResultadoSintese.Sucesso)?.caminho

    override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
        var mensagemErro: String? = null
        val textoFalado = textoFaladoNoIdiomaDoLivro(context, texto, voz)
        val cached = TtsChunkCache.getOrSynthesize(context, voz, ritmo, textoFalado) { temporary ->
            val config = AzureSpeechConfig(
                apiKey = SecurePreferences.getAzureSpeechKey(context),
                region = com.jonjonesbr.audiobookgen.data.AppPrefs(context).azureSpeechRegion
            )
            engine.synthesizeSync(textoFalado, voz, config, ritmo, temporary).fold(
                onSuccess = {
                    com.jonjonesbr.audiobookgen.data.UsoAzureStore.registrar(context, textoFalado.length)
                    true
                },
                onFailure = { erro -> mensagemErro = erro.message; false }
            )
        }
        return if (cached != null) {
            ultimoErro = null
            ResultadoSintese.Sucesso(cached.absolutePath)
        } else {
            val motivo = mensagemErro ?: "falha ao sintetizar áudio válido"
            ultimoErro = motivo
            Log.e(TAG, "Azure Speech synthesis error: $motivo")
            ResultadoSintese.Falha(motivo)
        }
    }
}

/** Síntese via motor TTS nativo Android (vozes instaladas no aparelho), com cache compartilhado. */
class AndroidTtsSynthesizer(private val context: Context) : TtsSynthesizer {
    companion object {
        private const val TAG = "AndroidTtsSynthesizer"
        private const val RITMO_BASE = 100f
        private const val MAX_TENTATIVAS = 2

        // Falhas efêmeras do motor (timeout, rede, serviço momentaneamente indisponível) —
        // ver descreverCodigoTts() em AndroidTtsEngine — valem retry. Erros de configuração
        // (voz inexistente, motor não instalado, ID inválido) são permanentes e não se
        // resolvem tentando de novo.
        private val PADROES_ERRO_TRANSITORIO = listOf(
            "timeout", "ERROR_NETWORK", "ERROR_SERVICE", "erro genérico (ERROR)"
        )

        private fun ehErroTransitorio(msg: String): Boolean =
            PADROES_ERRO_TRANSITORIO.any { msg.contains(it, ignoreCase = true) }
    }
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    // Um único "return" final (guard clause do cache + resultado se/senão) mantém a função
    // dentro do limite de 2 returns do detekt, sem perder o early-exit do cache hit.
    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        val speed = ritmo / RITMO_BASE
        var ultimaMensagem = "motivo desconhecido"
        val textoFalado = textoFaladoNoIdiomaDoLivro(context, texto, voz)
        val arquivo = TtsChunkCache.getOrSynthesize(
            context, voz, ritmo, textoFalado, AcabamentoAudio.modoNaLeitura()
        ) { arquivoTemporario ->
            var sucesso = false
            var tentativa = 1
            var deveParar = false
            while (!sucesso && !deveParar && tentativa <= MAX_TENTATIVAS) {
                val res = AndroidTtsEngineCache.synthesize(context, voz, textoFalado, arquivoTemporario, speed)
                sucesso = res.isSuccess
                if (!sucesso) {
                    ultimaMensagem = res.exceptionOrNull()?.message ?: "motivo desconhecido"
                    val podeTentarDeNovo = tentativa < MAX_TENTATIVAS &&
                        ehErroTransitorio(ultimaMensagem)
                    if (podeTentarDeNovo) {
                        Log.w(
                            TAG,
                            "Falha transitória (tentativa $tentativa/$MAX_TENTATIVAS): " +
                                "$ultimaMensagem — tentando de novo"
                        )
                    } else {
                        deveParar = true
                    }
                } else {
                    ultimaMensagem = ""
                }
                tentativa++
            }
            sucesso
        }
        return if (arquivo != null) {
            ultimoErro = null
            arquivo.absolutePath
        } else {
            Log.e(TAG, "Android TTS synthesis error: $ultimaMensagem")
            ultimoErro = ultimaMensagem
            null
        }
    }
}

/**
 * Síntese via Python (Edge TTS / Gemini TTS), delegada ao [PythonEngineUseCase].
 *
 * Para Gemini/OpenRouter e prévia de voz (AmostraVozUseCase), mantém uma chamada por vez via
 * [chamadaUnica] (event loop dedicado por chamada). Para Edge na leitura guiada (etapa E1c),
 * o Python mantém um event loop persistente em thread daemon, permitindo até 2 sínteses em
 * paralelo via [filaEdgeGuiada] (reprodução + prefetch).
 */
class PythonTtsSynthesizer(
    private val pythonUseCase: PythonEngineUseCase,
    private val configuracao: MotorParagrafoPython
) : TtsSynthesizer {
    private val TAG = "PythonTtsSynthesizer"
    @Volatile private var ultimoErro: String? = null

    override fun ultimoErro(): String? = ultimoErro

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? =
        (sintetizarComErro(texto, voz, ritmo) as? ResultadoSintese.Sucesso)?.caminho

    override suspend fun sintetizarComErro(texto: String, voz: String, ritmo: Int): ResultadoSintese {
        val velocidade = TtsRate.fromRitmo(ritmo)
        val resultado = executarComPolitica(configuracao.motor) {
            pythonUseCase.sintetizarParagrafo(texto, voz, velocidade, configuracao)
        }
        return when (resultado) {
            is SinteseResult.Success -> {
                ultimoErro = null
                ResultadoSintese.Sucesso(resultado.caminho)
            }
            is SinteseResult.Error -> {
                // resultado.mensagem já chega mapeada por TtsErrorMapper — sem isso o usuário
                // só via "motivo desconhecido" mesmo com diagnóstico real disponível.
                Log.e(TAG, "Synthesis error: ${resultado.mensagem}")
                ultimoErro = resultado.mensagem
                ResultadoSintese.Falha(resultado.mensagem)
            }
        }
    }

    companion object {
        internal const val CONCORRENCIA_EDGE_GUIADA = 2

        /** Uma chamada Python por vez para Gemini/OpenRouter e prévia de voz. */
        internal val chamadaUnica = Mutex()

        /** Limite de 2 chamadas simultâneas no loop persistente Edge da guiada (E1c). */
        internal val filaEdgeGuiada = Semaphore(CONCORRENCIA_EDGE_GUIADA)

        internal fun usaFilaParalelaEdge(motor: String): Boolean = motor == MotorTts.EDGE.id

        internal suspend fun <T> executarComPolitica(
            motor: String,
            filaUnica: Mutex = chamadaUnica,
            filaEdge: Semaphore = filaEdgeGuiada,
            block: suspend () -> T
        ): T = if (usaFilaParalelaEdge(motor)) {
            filaEdge.withPermit { block() }
        } else {
            filaUnica.withLock { block() }
        }
    }
}
