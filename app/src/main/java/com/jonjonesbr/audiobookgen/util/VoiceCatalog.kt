package com.jonjonesbr.audiobookgen.util

import android.content.Context
import android.os.Looper
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.tts.AndroidVoiceId
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Id da Santa inglesa do Kokoro (`am_santa`), que tem o mesmo nome da Santa pt-BR. */
private const val ID_SANTA_INGLES = "kokoro-en-am-santa"
private const val TIMEOUT_REIDRATACAO_SEG = 5L

data class VoiceOption(
    val id: String,
    val name: String,
    val language: String,
    val isMale: Boolean,
    val engine: String,
    /** Texto de ajuda exibido na tela de configurações */
    val description: String = "",
    /**
     * Voz-coringa de motores de terceiros (ex.: "NOT_SET" do MultiTTS) que delega a escolha
     * real de voz/idioma para dentro do próprio app do motor — não tem idioma/gênero reais pra
     * mostrar, então [displayLabel] não deve anexar esses sufixos nem o rótulo do motor.
     */
    val isGenerico: Boolean = false,
    /**
     * Voz do motor "android" cujo pacote de dados o próprio motor (ex.: Google TTS) ainda não
     * baixou no aparelho — sintetizar com ela falha até o usuário baixar pelas Configurações do
     * Android. Ver [com.jonjonesbr.audiobookgen.ui.VoiceDownloadFlow].
     */
    val precisaBaixarNoSistema: Boolean = false,
    /** False quando o gênero não está confirmado pela fonte do modelo. */
    val generoConhecido: Boolean = true,
    /** Voz do Android que o motor diz precisar de internet (Voice.isNetworkConnectionRequired). */
    val precisaInternet: Boolean = false,
    /** Qualidade que o motor Android informa (Voice.quality); 0 = não informada. Só vozes Android. */
    val qualidade: Int = 0
) {
    /**
     * Nome mostrado ao usuário. A Santa inglesa (`am_santa`) tem o mesmo nome da Santa pt-BR; por isso
     * recebe um rótulo que diz o idioma. O id e o sid não mudam.
     */
    fun nomeExibido(context: Context): String =
        if (id == ID_SANTA_INGLES) context.getString(R.string.voice_nome_santa_ingles) else name

    fun displayLabel(context: Context): String {
        if (isGenerico) return name
        return "${nomeExibido(context)} · ${metaLabel(context)}"
    }

    fun displayLabel(multilingualLabel: String, maleLabel: String, femaleLabel: String): String {
        if (isGenerico) return name
        return "$name · ${metaLabel(multilingualLabel, maleLabel, femaleLabel)}"
    }

    /**
     * Só a parte de idioma/gênero (sem o nome) — usada em listas que mostram nome e
     * metadados em linhas separadas (ex.: [VoiceBottomSheet]) para evitar uma única
     * linha longa e com quebra ruim.
     */
    fun metaLabel(context: Context): String =
        metaLabel(
            context.getString(R.string.voice_language_multilingual),
            context.getString(R.string.voice_gender_male),
            context.getString(R.string.voice_gender_female)
        )

    fun metaLabel(multilingualLabel: String, maleLabel: String, femaleLabel: String): String {
        val languageLabel = if (language == "multilingual") multilingualLabel else language
        if (!generoConhecido) return languageLabel
        val genderLabel = if (isMale) maleLabel else femaleLabel
        return "$languageLabel · $genderLabel"
    }
}

/** Assinatura de progresso dos downloads de pacote (mesma do Supertonic/Kokoro). */
typealias ProgressoDownload = (nome: String, pct: Float, bytes: Long, total: Long) -> Unit

/**
 * UM pacote de download que habilita N vozes (V6 T2.1 — RN-3).
 *
 * A unidade de download é o PACOTE, nunca a voz individual — uma voz nunca é baixada sozinha.
 * O estado de prontidão ([isPronto]) pertence ao pacote.
 */
data class PacoteVozes(
    /** Raiz do modelo (o que o [VoiceCatalog.modelRootId] devolve) — ex.: "kokoro". */
    val id: String,
    /** Motor que sintetiza as vozes do pacote (ex.: "kokoro", "onnx"). */
    val engine: String,
    /** Nome amigável do pacote para UI. */
    val nomeExibicao: String,
    /** Tamanho ÚNICO do download do pacote em MB (não por voz). */
    val tamanhoDownloadMb: Int,
    /** Vozes habilitadas por este download. */
    val vozes: List<VoiceOption>,
    /** Prontidão do DOWNLOAD do pacote (não por voz). */
    val isPronto: (Context) -> Boolean,
    /** Bytes ocupados em disco quando baixado (0 = não baixado). */
    val tamanhoOcupadoBytes: (Context) -> Long = { 0L },
    /** Mecanismo de download do pacote (null = nuvem, sem download). */
    val download: (suspend (Context, ProgressoDownload) -> Unit)? = null,
    /** Remove o pacote do disco (restaura o estado "não baixado"). */
    val delete: (Context) -> Unit = {},
    /** Pacote que só aparece no catálogo quando já estiver instalado ([VoiceCatalog.visivelParaDownload]). */
    val ocultoSemInstalacao: Boolean = false,
    /** Idiomas do pacote quando ele não lista vozes próprias. */
    val idiomas: List<String> = emptyList(),
    /** Motivo (string res) pelo qual o pacote não fica pronto com um download agora; null = baixar resolve. */
    val bloqueio: (Context) -> Int? = { null },
    /** O aparelho atende ao que o motor exige; se não, o pacote some das listas. */
    val compativel: () -> Boolean = { true }
)

/** Vozes separadas pela correspondência com o idioma atual do app. */
data class GruposVozesPorIdioma(
    val idiomaPreferido: String?,
    val recomendadas: List<VoiceOption>,
    val outras: List<VoiceOption>
)

@Suppress("TooManyFunctions")
object VoiceCatalog {

    private class CatalogoLocal(val pacotes: List<PacoteVozes>) {
        // A reidratação pode adicionar vários pacotes. Indexe só o retrato que chegar a ser consultado.
        val porVoz by lazy {
            buildMap<String, PacoteVozes> {
                for (pacote in pacotes) {
                    for (voz in pacote.vozes) putIfAbsent(voz.id, pacote)
                }
            }
        }
        val porMotor by lazy { pacotes.groupBy { it.engine } }
        val vozes by lazy { porMotor.mapValues { (_, lista) -> lista.flatMap { it.vozes } } }
    }

    @Volatile
    private var locais = CatalogoLocal(VoiceCatalogLocal.pacotesPadrao())

    /** Latch da reidratação em segundo plano; null = nada a esperar. */
    @Volatile
    private var reidratacao: CountDownLatch? = null

    /** Thread que roda a reidratação. Ela nunca espera o próprio latch (evita deadlock). */
    @Volatile
    private var threadReidratadora: Thread? = null

    private val esperaJaRegistrada = AtomicBoolean(false)

    /** Converte IDs Edge descontinuados pela Microsoft salvos em preferências para os equivalentes ativos. */
    fun migrarVozEdgeRemovida(voiceId: String): String = VoiceCatalogNuvem.migrarVozEdgeRemovida(voiceId)

    /** Atualiza as vozes personalizadas do motor compatível com OpenAI (vazio volta às vozes padrão). */
    fun atualizarVozesOpenAi(raw: String) = VoiceCatalogNuvem.atualizarVozesOpenAi(raw)

    /**
     * Roda [bloco] (que registra pacotes no catálogo) em segundo plano, para não travar o cold
     * start. Leituras do catálogo feitas enquanto o bloco roda esperam o fim dele (com timeout),
     * assim nunca veem pacotes faltando. Escritas não esperam.
     */
    fun reidratarEmSegundoPlano(bloco: () -> Unit) {
        val latch = CountDownLatch(1)
        reidratacao = latch
        val reidratadora = kotlin.concurrent.thread(start = false, name = "voice-rehydrate") {
            try {
                bloco()
            } catch (@Suppress("TooGenericExceptionCaught") t: Throwable) {
                Log.e("VoiceCatalog", "Falha ao reidratar vozes em segundo plano", t)
            } finally {
                latch.countDown()
            }
        }
        threadReidratadora = reidratadora
        reidratadora.start()
    }

    /** Espera a reidratação terminar (no máximo 5 s). Não espera quem é a própria reidratadora. */
    private fun aguardarReidratacao() {
        val latch = reidratacao ?: return
        if (latch.count == 0L || Thread.currentThread() === threadReidratadora) return
        val inicio = System.nanoTime()
        var estourou = false
        try {
            estourou = !latch.await(TIMEOUT_REIDRATACAO_SEG, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val esperaMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio)
        if (deveRegistrarEspera(esperaMs, estourou) && esperaJaRegistrada.compareAndSet(false, true)) {
            registrarEsperaReidratacao(esperaMs, estourou)
        }
    }

    private fun registrarEsperaReidratacao(esperaMs: Long, estourou: Boolean) {
        val naThreadPrincipal = Looper.myLooper() == Looper.getMainLooper()
        CrashLogWriter.log(
            null,
            "esperaReidratacaoVozes",
            "espera=${esperaMs}ms, naThreadPrincipal=$naThreadPrincipal, estourou=$estourou"
        )
    }

    /** Registra um pacote de vozes local em runtime (Parte B — BYOM). Copy-on-write. */
    @Synchronized
    fun registrarPacoteLocal(pacote: PacoteVozes) {
        if (locais.pacotes.none { it.id == pacote.id }) {
            locais = CatalogoLocal(locais.pacotes + pacote)
        }
    }

    /** Remove um pacote registrado em runtime (gestão de modelos — Parte B/BYOM). */
    @Synchronized
    fun removerPacoteLocal(id: String) {
        locais = CatalogoLocal(locais.pacotes.filterNot { it.id == id })
    }

    /** Voz → pacote que a habilita (1 download → N vozes). Null = sem download (nuvem). */
    fun pacoteDaVoz(vozId: String): PacoteVozes? {
        aguardarReidratacao()
        return locais.porVoz[vozId]
    }

    fun pacotesDoEngine(engine: String): List<PacoteVozes> {
        aguardarReidratacao()
        return locais.porMotor[engine].orEmpty()
    }

    /** Todos os pacotes registrados (built-ins + BYOM em runtime) — gestão de Ajustes. */
    fun pacotesRegistrados(): List<PacoteVozes> {
        aguardarReidratacao()
        return locais.pacotes
    }

    private fun vozesDosPacotes(engine: String): List<VoiceOption> {
        aguardarReidratacao()
        return locais.vozes[engine].orEmpty()
    }

    fun forEngine(engine: String): List<VoiceOption> = when (MotorTts.deId(engine)) {
        MotorTts.EDGE -> VoiceCatalogNuvem.edgeVoices
        MotorTts.GEMINI -> VoiceCatalogNuvem.geminiVoices
        MotorTts.ELEVENLABS -> VoiceCatalogNuvem.elevenLabsVoices
        MotorTts.OPENAI -> VoiceCatalogNuvem.openAiVoices()
        MotorTts.AZURE -> VoiceCatalogNuvem.azureVoices
        else -> vozesDosPacotes(engine).ifEmpty { VoiceCatalogNuvem.edgeVoices }
    }

    /** Voice options exposed by the main in-app selector (Android voices have a separate flow). */
    fun forVoiceSelection(): List<VoiceOption> =
        listOf(
            "phonon", "pokka", "zonos", "neutts", "moss", "onnx", "kokoro", "pocket",
            "edge", "gemini", "elevenlabs", "openai", "azure"
        ).flatMap(::forEngine)

    fun defaultFor(engine: String): VoiceOption = forEngine(engine).first()

    /** Indica se [voiceId] pertence de fato ao motor [motor] (inclui Edge/Gemini sem prefixo). */
    fun vozPertenceAoMotor(voiceId: String?, motor: String): Boolean {
        val id = voiceId?.takeIf { it.isNotBlank() } ?: return false
        return when (MotorTts.deId(motor)) {
            MotorTts.ANDROID -> AndroidVoiceId.isAndroidVoice(id)
            MotorTts.GEMINI -> find("gemini", id) != null
            MotorTts.EDGE -> effectiveEngine(id, motor) == motor && find("gemini", id) == null
            else -> effectiveEngine(id, "") == motor
        }
    }

    /**
     * Garante uma voz compatível com [motor]: mantém [vozAtual] se já pertencer a [motor];
     * caso contrário retorna a voz padrão de [motor] (ou null para Android, cuja voz vem do aparelho).
     */
    fun vozCompativelComMotor(vozAtual: String?, motor: String): String? = when {
        vozPertenceAoMotor(vozAtual, motor) -> vozAtual
        MotorTts.deId(motor) == MotorTts.ANDROID -> null
        else -> defaultFor(motor).id
    }

    /**
     * Separa vozes explicitamente identificadas com o idioma do app das demais.
     * Para português sem região, o app prioriza pt-BR; uma voz genérica "pt" ou
     * multilíngue não é apresentada como especificamente brasileira.
     */
    fun agruparPorIdiomaPreferido(
        voices: List<VoiceOption>,
        idiomaPreferido: String?
    ): GruposVozesPorIdioma {
        val preferido = parseLanguageTag(idiomaPreferido)?.let { locale ->
            if (locale.language.equals("pt", ignoreCase = true) && locale.country.isBlank()) {
                Locale.forLanguageTag("pt-BR")
            } else {
                locale
            }
        }
        val (recomendadas, outras) = if (preferido == null) {
            emptyList<VoiceOption>() to voices
        } else {
            voices.partition { voice ->
                if (voice.isGenerico) return@partition false
                val localeVoz = parseLanguageTag(voice.language) ?: return@partition false
                localeVoz.language.equals(preferido.language, ignoreCase = true) &&
                    (preferido.country.isBlank() ||
                        localeVoz.country.equals(preferido.country, ignoreCase = true))
            }
        }
        return GruposVozesPorIdioma(
            idiomaPreferido = preferido?.toLanguageTag(),
            recomendadas = recomendadas,
            outras = outras
        )
    }

    private fun parseLanguageTag(tag: String?): Locale? {
        val normalized = tag?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() }
            ?: return null
        if (normalized.equals("multilingual", ignoreCase = true)) return null
        return Locale.forLanguageTag(normalized).takeIf {
            it.language.isNotBlank() && !it.language.equals("und", ignoreCase = true)
        }
    }

    fun find(engine: String, id: String?): VoiceOption? =
        forEngine(engine).firstOrNull { it.id == id }

    /** Busca uma voz pelo ID em todos os engines (útil ao trocar de motor TTS). */
    fun findAny(id: String?): VoiceOption? {
        if (id == null) return null
        aguardarReidratacao()
        return VoiceCatalogNuvem.find(id)
            ?: locais.porVoz[id]?.vozes?.firstOrNull { it.id == id }
    }

    /**
     * Resolve o motor que realmente vai sintetizar [voiceId], que pode divergir do motor salvo
     * em preferências ([fallbackMotor]). Vozes de pacote local resolvem pelo PACOTE (BYOM e
     * motores novos herdam isso automaticamente); nuvem/Android resolvem por prefixo.
     */
    fun effectiveEngine(voiceId: String, fallbackMotor: String): String =
        pacoteDaVoz(voiceId)?.engine
            ?: if (AndroidVoiceId.isAndroidVoice(voiceId)) {
                MotorTts.ANDROID.id
            } else {
                MotorTts.porPrefixoDeVoz(voiceId)?.id ?: fallbackMotor
            }

    /** Retorna a raiz do modelo/pacote que a voz compartilha (ex.: kokoro-pf-dora → "paradee-ptbr"). */
    fun modelRootId(voiceId: String): String {
        pacoteDaVoz(voiceId)?.let { return it.id }
        return when {
            voiceId.startsWith("supertonic-v3-") -> "supertonic-v3"
            voiceId.startsWith("supertonic-") -> "supertonic-m1"
            voiceId.startsWith("kokoro-") -> {
                val migrada = ParadeeVozes.migrarVozKokoroRemovida(voiceId)
                pacoteDaVoz(migrada)?.id ?: ParadeeVozes.PACOTE_ID
            }
            else -> voiceId
        }
    }

    /** Prontidão de download da voz: delega ao PACOTE. Voz de nuvem (sem pacote) = sempre pronto. */
    fun modeloProntoParaVoz(vozId: String, context: Context): Boolean =
        pacoteDaVoz(vozId)?.isPronto?.invoke(context) ?: true

    fun visivelParaDownload(ocultoSemInstalacao: Boolean, instalado: () -> Boolean): Boolean =
        !ocultoSemInstalacao || instalado()

    fun visivelNoCatalogo(compativel: Boolean, ocultoSemInstalacao: Boolean, instalado: () -> Boolean): Boolean =
        compativel && visivelParaDownload(ocultoSemInstalacao, instalado)

    /** Pacotes que a Central de downloads e o card "Vozes offline" de Ajustes exibem. */
    fun pacotesVisiveis(context: Context): List<PacoteVozes> =
        pacotesRegistrados().filter { pacote ->
            visivelNoCatalogo(pacote.compativel(), pacote.ocultoSemInstalacao) { pacote.isPronto(context) }
        }

    /** Remove do seletor as vozes de pacotes incompatíveis ou ocultos e não instalados ([visivelNoCatalogo]). */
    fun vozesVisiveis(vozes: List<VoiceOption>, context: Context): List<VoiceOption> {
        val idsOcultos = pacotesRegistrados()
            .filterNot { pacote ->
                visivelNoCatalogo(pacote.compativel(), pacote.ocultoSemInstalacao) { pacote.isPronto(context) }
            }
            .flatMap { pacote -> pacote.vozes.map { it.id } }
            .toSet()
        return vozes.filterNot { it.id in idsOcultos }
    }

    fun previewClipUrl(
        vozId: String,
        idioma: String = VoiceCatalogPrevias.IDIOMA_PREVIA_SUPERTONIC,
    ): String? = VoiceCatalogPrevias.previewClipUrl(vozId, idioma)

    fun previewAssetName(
        vozId: String,
        idioma: String = VoiceCatalogPrevias.IDIOMA_PREVIA_SUPERTONIC,
    ): String? = VoiceCatalogPrevias.previewAssetName(vozId, idioma)

    fun usarClipeEmbarcadoPrimeiro(vozId: String, pacotePronto: Boolean): Boolean =
        VoiceCatalogPrevias.usarClipeEmbarcadoPrimeiro(vozId, pacotePronto)

    fun idiomaPreviaSupertonic(vozId: String, idioma: String): String =
        VoiceCatalogPrevias.idiomaPreviaSupertonic(vozId, idioma)

    fun previewSampleText(voice: VoiceOption): String = VoiceCatalogPrevias.previewSampleText(voice)
}

/** Acima disso, uma leitura do catálogo que espera a reidratação deixa rastro no arquivo de erro. */
private const val LIMITE_ESPERA_REIDRATACAO_MS = 300L

/** Regra pura: registra se a espera passou de 300 ms ou se estourou o tempo máximo. */
internal fun deveRegistrarEspera(esperaMs: Long, estourou: Boolean): Boolean =
    estourou || esperaMs > LIMITE_ESPERA_REIDRATACAO_MS
