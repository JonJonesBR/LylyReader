package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.VariacaoVits
import com.jonjonesbr.audiobookgen.domain.versaoEfetivaSupertonic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Cache compartilhado pela guiada e pelos bridges de conversão, com publicação atômica. */
object TtsChunkCache {
    /** Ritmo de narração normal (100%). */
    private const val RITMO_NORMAL = 100
    private const val PREFIX = "tts_v2_"
    private const val TAMANHO_HASH_HEX = 16
    private const val TAMANHO_MINIMO_AUDIO = 500L
    private const val BLOCO_COPIA_BYTES = 64 * 1024
    private val RIFF = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WAVE = "WAVE".toByteArray(Charsets.US_ASCII)
    private val ID3 = "ID3".toByteArray(Charsets.US_ASCII)
    // Incrementar quando formato, parâmetros ou comportamento de síntese mudar.
    private const val VERSAO_SINTESE = 1
    private const val POCKET_PASSOS_DO_CACHE_SEM_SUFIXO = 1
    /** Expressividade (0,1) com que o cache Pocket sem sufixo foi gerado. */
    private const val POCKET_EXPRESSIVIDADE_DO_CACHE_SEM_SUFIXO = 1
    private val sintetizacoesEmAndamento = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val manutencao = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ultimaVerificacaoTeto = java.util.concurrent.atomic.AtomicLong(0L)
    private const val INTERVALO_VERIFICACAO_TETO_MS = 5 * 60 * 1000L
    private const val INTERVALO_TOQUE_LRU_MS = 60 * 1000L
    private val sha256PorThread = object : ThreadLocal<MessageDigest>() {
        override fun initialValue(): MessageDigest = MessageDigest.getInstance("SHA-256")
    }

    private fun dir(context: Context): File = context.cacheDir

    /**
     * Supertonic sem o travessão de diálogo (ver TextoSupertonic): o áudio antigo, com a vírgula
     * inicial, não é reaproveitado.
     */
    private const val SUFIXO_TRAVESSAO_SUPERTONIC = "-dash1"
    private const val SUFIXO_SUPERTONIC_V3 = "-dash2"

    private fun revisaoSupertonic(voice: String): String =
        if (voice.startsWith("supertonic-v3-")) {
            "supertonic-v3$SUFIXO_SUPERTONIC_V3"
        } else {
            "supertonic-v2$SUFIXO_TRAVESSAO_SUPERTONIC"
        }

    /** BYOM usa ID derivado do hash do pacote; revisar estes tokens ao atualizar modelos oficiais. */
    @Suppress("CyclomaticComplexMethod") // um `when` plano por motor
    internal fun revisaoModelo(voice: String): String = when {
        voice.startsWith("supertonic-") -> revisaoSupertonic(voice)
        ParadeeVozes.ehParadee(voice) -> ParadeeVozes.revisaoCache(voice)
        TinyVocaVozes.ehTinyVoca(voice) -> TinyVocaVozes.revisaoCache(voice).orEmpty()
        KittenVozes.ehKitten(voice) -> KittenVozes.revisaoCache(voice).orEmpty()
        voice.startsWith("kokoro-") -> ParadeeVozes.revisaoCache(ParadeeVozes.migrarVozKokoroRemovida(voice))
        // Pocket "-eosolha1": fim da fala só vale com silêncio depois; "-ini1": 60 ms de silêncio no início.
        voice == "pocket-ptbr-rafael" -> "pocket-tts-3.3.0-per-language-tokenizers-v4-decoder-frame-by-frame-rafael-nofilter-pause500-nodash-v2-retry1-retic1-eosolha1-ini1"
        voice.startsWith("pocket-") -> "pocket-tts-3.3.0-per-language-tokenizers-v4-decoder-frame-by-frame-pause500-nodash-v2-retry1-retic1-eosolha1-ini1"
        voice.startsWith(PhononVozes.PREFIXO) -> PhononVozes.revisaoCache(voice)
        voice.startsWith(NeuTtsVozes.PREFIXO) -> NeuTtsVozes.REVISAO_CACHE
        voice == MossVozes.PACOTE_IASMIN -> "moss-ptbr-iasmin-v2"
        voice.startsWith(MossVozes.PREFIXO) -> "moss-ptbr-4voices-ptrefs-v3"
        voice.startsWith(ZonosVozes.PREFIXO) -> ZonosVozes.REVISAO_CACHE
        voice.startsWith(PokkaVozes.PREFIXO) -> PokkaVozes.REVISAO_CACHE
        else -> revisaoOutrasVozes(voice)
    }

    private fun revisaoOutrasVozes(voice: String): String = when {
        voice.startsWith("mms-por::") -> "mms-tts-por-v1"
        voice.startsWith("android::") -> "android-engine"
        voice.startsWith("elevenlabs-") -> "elevenlabs-" + ElevenLabsTtsEngine.MODEL_ID_RESERVA
        voice.startsWith(OpenAiCompatibleTtsEngine.PREFIXO_VOZ) -> "openai-default"
        voice.startsWith(AzureSpeechTtsEngine.PREFIXO_VOZ) -> "azure-mp3-24k"
        voice.contains("::") -> "byom-" + voice.substringBefore("::")
        else -> "python-" + voice.substringBefore('-')
    }

    /**
     * Supertonic: a revisão depende do texto e de o pacote V1 estar instalado (ver
     * [versaoEfetivaSupertonic]). Sem V1, inglês é cacheado como v2, igual ao áudio que o motor gera.
     */
    internal fun revisaoModelo(voice: String, texto: String, v1Pronto: Boolean): String =
        revisaoModelo(voice, texto) { v1Pronto }

    private fun revisaoModelo(voice: String, texto: String, verificarV1: () -> Boolean): String =
        if (voice.startsWith("supertonic-")) {
            val versao = versaoEfetivaSupertonic(voice, texto, verificarV1)
            val sufixo = if (versao == "v3") SUFIXO_SUPERTONIC_V3 else SUFIXO_TRAVESSAO_SUPERTONIC
            "supertonic-$versao$sufixo"
        } else {
            revisaoModelo(voice)
        }

    @OptIn(ExperimentalStdlibApi::class)
    internal fun hashTexto(texto: String): String {
        val digest = sha256PorThread.get() ?: MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(texto.toByteArray(Charsets.UTF_8))
        return bytes.toHexString(0, TAMANHO_HASH_HEX / 2)
    }

    /** Revisão do modelo + opções que mudam o áudio (passos e, no Pocket, a expressividade). */
    internal fun revisaoModelo(
        context: Context,
        voice: String,
        texto: String,
        speedPct: Int = RITMO_NORMAL,
        ajustes: AjustesSintese? = null
    ): String {
        val base = revisaoComOpcoes(context, voice, texto, ajustes)
        val comOpenAi = revisaoComOpcoesOpenAi(base, context, voice)
        return revisaoComModeloElevenLabs(comOpenAi, voice, speedPct)
    }

    private fun revisaoComOpcoesOpenAi(base: String, context: Context, voice: String): String {
        val prefs = if (voice.startsWith(OpenAiCompatibleTtsEngine.PREFIXO_VOZ)) {
            runCatching { AppPrefs(context) }.getOrNull()
        } else {
            null
        }
        return if (prefs == null) {
            base
        } else {
            revisaoComOpcoesOpenAi(
                revisaoAtual = base,
                voiceId = voice,
                baseUrl = prefs.openAiTtsUrl,
                modelo = prefs.openAiTtsModel,
                instrucoes = prefs.openAiTtsInstructions
            )
        }
    }

    internal fun revisaoComOpcoesOpenAi(
        revisaoAtual: String,
        voiceId: String,
        baseUrl: String,
        modelo: String,
        instrucoes: String
    ): String = if (voiceId.startsWith(OpenAiCompatibleTtsEngine.PREFIXO_VOZ)) {
        OpenAiCompatibleTtsEngine.revisaoCache(baseUrl, modelo, instrucoes)
    } else {
        revisaoAtual
    }

    /**
     * ElevenLabs: o áudio leva o nome do modelo que vai gerá-lo (v3 no ritmo normal, v2 nos outros ou depois de
     * uma recusa do v3). O cache antigo, todo gerado no v2, continua valendo para o v2.
     */
    internal fun revisaoComModeloElevenLabs(base: String, voice: String, speedPct: Int): String =
        if (voice.startsWith("elevenlabs-")) "elevenlabs-" + ElevenLabsTtsEngine.modeloPara(speedPct) else base

    private fun expressividade(ajustes: AjustesSintese?, prefs: AppPrefs?): Int =
        ajustes?.expressividade ?: prefs?.pocketExpressividade ?: AppPrefs.POCKET_EXPRESSIVIDADE_PADRAO

    private fun revisaoComOpcoes(context: Context, voice: String, texto: String, ajustes: AjustesSintese?): String {
        val base = revisaoModelo(voice, texto) {
            runCatching { SupertonicAssetManager.isV1Ready(context) }.getOrDefault(false)
        }
        val pocket = voice.startsWith("pocket-")
        val supertonic = voice.startsWith("supertonic-")
        if (!pocket && !supertonic && "::" !in voice) return base
        val prefs = runCatching { AppPrefs(context) }.getOrNull()
        val passos = when {
            prefs == null -> 0
            pocket -> ajustes?.passos ?: prefs.pocketPassos
            supertonic -> com.jonjonesbr.audiobookgen.domain.passosSupertonicEfetivos(
                voice, ajustes?.passos ?: prefs.supertonicSteps
            )
            else -> 0
        }
        val comPassos = revisaoComPassos(base, voice, passos)
        val comExpressividade = if (pocket) {
            revisaoComExpressividade(comPassos, voice, expressividade(ajustes, prefs))
        } else comPassos
        return if ("::" in voice) {
            revisaoComVariacaoVits(comExpressividade, voice, prefs?.vitsVariacao ?: VariacaoVits.PADRAO)
        } else {
            comExpressividade
        }
    }

    /**
     * Variação da entonação das vozes importadas/baixadas (Piper e outras VITS, todas com "::" no id) fora do
     * padrão ganha sufixo; o padrão mantém o cache. Um pacote Kokoro importado também leva o sufixo, sem
     * mudar o áudio: só refaz os trechos, o que é mais simples do que abrir o manifesto a cada trecho.
     */
    internal fun revisaoComVariacaoVits(base: String, voice: String, nivel: Int): String =
        if ("::" in voice) base + VariacaoVits.sufixoCache(nivel) else base

    /**
     * Os passos alteram o áudio, então um valor não reaproveita o cache de outro. Pocket com 1 passo (o padrão
     * antigo, com que o cache sem sufixo foi gerado) fica sem sufixo; o Supertonic leva sempre os passos na
     * chave, porque o padrão mudou (12 → 5) e o cache sem sufixo foi gerado com 12.
     */
    internal fun revisaoComPassos(base: String, voice: String, passos: Int): String = when {
        // "-ritmo1": trechos refeitos quando a fala sai comprimida contra o ritmo habitual da voz (RitmoDaVoz).
        // "-ritmo2": detecção mais sensível e, se ainda faltar fala, o trecho é sintetizado em duas metades.
        // "-ritmo3": a V3 mede o áudio corrigido contra o pedido e preserva a entonação de continuação.
        voice.startsWith("supertonic-v3-") -> "$base-passos$passos-ritmo3"
        voice.startsWith("supertonic-") -> "$base-passos$passos-ritmo2"
        voice.startsWith("pocket-") && passos != POCKET_PASSOS_DO_CACHE_SEM_SUFIXO ->
            "$base-passos$passos"
        else -> base
    }

    /**
     * Expressividade do Pocket (temperatura em décimos) ganha sufixo, menos a 0,1, com que o cache sem sufixo
     * foi gerado (o padrão antigo). Assim o padrão novo (1,0) não reaproveita os trechos feitos com 0,1.
     */
    internal fun revisaoComExpressividade(base: String, voice: String, decimos: Int): String =
        if (voice.startsWith("pocket-") && decimos != POCKET_EXPRESSIVIDADE_DO_CACHE_SEM_SUFIXO) {
            "$base-temp$decimos"
        } else {
            base
        }

    fun file(
        context: Context,
        voice: String,
        speedPct: Int,
        text: String,
        modelRevision: String = revisaoModelo(context, voice, text, speedPct)
    ): File {
        val chave = "$VERSAO_SINTESE\u0000$modelRevision\u0000$voice\u0000$speedPct\u0000$text"
        return File(dir(context), "tts_v2_" + hashTexto(chave) + ".wav")
    }

    /** Aceita apenas áudio WAV/MP3 completo, nunca arquivo parcial. */
    internal fun arquivoValido(file: File): Boolean {
        if (!file.isFile || file.length() < TAMANHO_MINIMO_AUDIO) return false
        return try {
            FileInputStream(file).use { input ->
                val header = ByteArray(12)
                if (input.read(header) < 4) return false
                val wav = RIFF.indices.all { header[it] == RIFF[it] && header[8 + it] == WAVE[it] }
                val mp3Tag = ID3.indices.all { header[it] == ID3[it] }
                val mp3Frame = (header[0].toInt() and 0xFF) == 0xFF &&
                    (header[1].toInt() and 0xE0) == 0xE0
                wav || mp3Tag || mp3Frame
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * O motor produz uma única entrada sem acabamento, inclusive quando a guiada e a conversão
     * chegam juntas. A guiada publica a sua cópia aparada em separado, sob a mesma chave de antes.
     * Um acerto nessa cópia dispensa até consultar o original, que o teto já pode ter removido.
     */
    @Suppress("LongParameterList")
    suspend fun getOrSynthesize(
        context: Context,
        voice: String,
        speedPct: Int,
        text: String,
        acabamento: AcabamentoAudio.Modo = AcabamentoAudio.Modo.NENHUM,
        ajustes: AjustesSintese? = null,
        synthesize: suspend (File) -> Boolean
    ): File? {
        val revisao = revisaoModelo(context, voice, text, speedPct, ajustes)
        val original = file(context, voice, speedPct, text, revisao)
        if (acabamento == AcabamentoAudio.Modo.NENHUM) {
            return obterOuSintetizar(context, original, synthesize = synthesize)
        }
        val final = file(context, voice, speedPct, text, revisao + acabamento.sufixo)
        return obterOuSintetizar(context, final) { temporario ->
            val bruto = obterOuSintetizar(context, original, synthesize = synthesize)
            if (bruto != null) {
                if (!AcabamentoAudio.aplicarPara(bruto, temporario, acabamento, voice)) {
                    bruto.copyTo(temporario, overwrite = true, bufferSize = BLOCO_COPIA_BYTES)
                }
                val sidecarBruto = NeuTtsWordMarks.sidecarDe(bruto)
                if (acabamento == AcabamentoAudio.Modo.VOLUME && sidecarBruto.isFile) {
                    sidecarBruto.copyTo(NeuTtsWordMarks.sidecarDe(temporario), overwrite = true)
                }
            }
            bruto != null
        }
    }

    private fun consultar(arquivo: File): File? = arquivo.takeIf(::arquivoValido)?.also {
        val agora = System.currentTimeMillis()
        if (agora - it.lastModified() >= INTERVALO_TOQUE_LRU_MS) {
            it.setLastModified(agora) // uso recente: entra por último na fila de limpeza
        }
    }

    /**
     * Chamadas simultâneas para a mesma chave aguardam um único produtor. O áudio é gerado
     * em temporário no mesmo diretório e só é publicado após validação por rename atômico.
     *
     * Quem espera e recebe nulo (o produtor foi cancelado ou falhou, p.ex. um preparo cancelado pela
     * notificação ou pela troca de voz) tenta UMA vez como produtor, se ainda estiver ativo: o cancelamento
     * de outro chamador não derruba a leitura que esperava o mesmo trecho. Se outro chamador já tiver assumido
     * a chave nessa nova tentativa, espera por ele, sem tentar de novo. Não há laço: no máximo duas tentativas.
     */
    @Suppress("ReturnCount")
    private suspend fun obterOuSintetizar(
        context: Context,
        target: File,
        podeRetentar: Boolean = true,
        synthesize: suspend (File) -> Boolean
    ): File? {
        consultar(target)?.let { return it }

        val key = target.absolutePath
        val pending = CompletableDeferred<File?>()
        val active = sintetizacoesEmAndamento.putIfAbsent(key, pending)
        if (active != null) {
            val publicado = active.await()?.takeIf(::arquivoValido)
            // Produtor sem resultado com quem espera ainda ativo: tenta uma vez como produtor (ver KDoc).
            if (publicado != null || !podeRetentar || !currentCoroutineContext().isActive) return publicado
            return obterOuSintetizar(context, target, podeRetentar = false, synthesize = synthesize)
        }

        var published: File? = null
        var temporary: File? = null
        try {
            consultar(target)?.let {
                published = it
                return it
            }

            val parent = target.parentFile ?: return null
            if (!parent.exists() && !parent.mkdirs()) return null
            temporary = File.createTempFile("tts_", ".tmp", parent)
            if (!synthesize(temporary) || !arquivoValido(temporary)) return null

            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            moverSidecarPalavras(temporary, target)
            temporary = null
            if (target.isFile) {
                published = target
                aparaSeNecessario(context, emSegundoPlano = true)
                return target
            }
            apagarComSidecar(target)
            return null
        } finally {
            temporary?.let(::apagarComSidecar)
            sintetizacoesEmAndamento.remove(key, pending)
            pending.complete(published)
        }
    }

    /**
     * A conversão mantém as pausas originais. Ajusta o volume só na cópia do job para evitar uma
     * terceira entrada no cache, mas ainda aproveita as cópias com volume de versões anteriores.
     */
    @Suppress("LongParameterList")
    fun synthesizeSync(
        context: Context,
        voice: String,
        speedPct: Int,
        text: String,
        output: File,
        ajustes: AjustesSintese? = null,
        synthesize: (File) -> Boolean
    ): Boolean = runBlocking {
        val acabamento = AcabamentoAudio.modoNaConversao(context)
        val revisao = revisaoModelo(context, voice, text, speedPct, ajustes)
        val pronto = if (acabamento == AcabamentoAudio.Modo.VOLUME) {
            consultar(file(context, voice, speedPct, text, revisao + acabamento.sufixo))
        } else {
            null
        }
        val cached = pronto ?: obterOuSintetizar(context, file(context, voice, speedPct, text, revisao)) {
            synthesize(it)
        } ?: return@runBlocking false
        val aplicouDireto = pronto == null &&
            AcabamentoAudio.aplicarPara(cached, output, acabamento, voice)
        if (!aplicouDireto) {
            cached.copyTo(output, overwrite = true, bufferSize = BLOCO_COPIA_BYTES)
        }
        arquivoValido(output)
    }

    /** Arquivos de áudio publicados (não conta os temporários em andamento). */
    private fun arquivosPublicados(context: Context): List<File> =
        dir(context).listFiles { f -> f.name.startsWith(PREFIX) && f.isFile }?.toList().orEmpty()

    /** Tamanho total dos áudios em cache, em bytes. */
    fun tamanhoBytes(context: Context): Long =
        arquivosPublicados(context).sumOf { it.length() } + arquivosPython(context).sumOf { it.length() }

    /**
     * Apaga os áudios usados há mais tempo até o total voltar a ~80% de [tetoBytes]
     * (ver [CachePolicy]). 0 = sem limite. Devolve quantos arquivos removeu.
     */
    fun aparar(context: Context, tetoBytes: Long, agora: Long = System.currentTimeMillis()): Int {
        if (tetoBytes <= 0L) return 0
        // O teto vale para os dois caches de áudio juntos: o das vozes do leitor (tts_v2_*) e o
        // dos trechos das vozes online gerados na conversão de audiobook (Python, audio_chunks/*.bin).
        val pasta = dir(context)
        val arquivos = buildList<CachePolicy.Arquivo> {
            adicionarArquivos(pasta) { it.startsWith(PREFIX) }
            adicionarArquivos(File(pasta, "audio_chunks")) { it.endsWith(".bin") }
        }
        val remover = CachePolicy.selecionarParaRemover(arquivos, tetoBytes, agora)
        return remover.count { item ->
            val arquivo = File(item.nome)
            // O player pode ter voltado a usar o trecho durante a varredura.
            val apagou = agora - arquivo.lastModified() >= CachePolicy.PROTEGER_RECENTES_MS && arquivo.delete()
            if (apagou) NeuTtsWordMarks.sidecarDe(arquivo).delete()
            apagou
        }
    }

    /** Uma leitura dos atributos por arquivo. Não monta mapas intermediários de caminhos e arquivos. */
    private fun MutableList<CachePolicy.Arquivo>.adicionarArquivos(pasta: File, aceitar: (String) -> Boolean) {
        for (nome in pasta.list().orEmpty()) {
            if (!aceitar(nome)) continue
            val arquivo = File(pasta, nome)
            val dados = runCatching {
                Files.readAttributes(arquivo.toPath(), BasicFileAttributes::class.java)
            }.getOrNull()
            if (dados?.isRegularFile == true) {
                add(CachePolicy.Arquivo(arquivo.path, dados.size(), dados.lastModifiedTime().toMillis()))
            }
        }
    }

    private fun arquivosPython(context: Context): List<File> =
        File(context.cacheDir, "audio_chunks")
            .listFiles { f -> f.name.endsWith(".bin") && f.isFile }?.toList().orEmpty()

    /** Limpeza pelo teto salvo nas preferências; no máximo uma verificação a cada 5 minutos. */
    fun aparaSeNecessario(context: Context, emSegundoPlano: Boolean = false) {
        val agora = System.currentTimeMillis()
        val anterior = ultimaVerificacaoTeto.get()
        if (agora - anterior < INTERVALO_VERIFICACAO_TETO_MS || !ultimaVerificacaoTeto.compareAndSet(anterior, agora)) return
        // A publicação do áudio não precisa esperar a varredura de todo o cache.
        if (emSegundoPlano) {
            val app = context.applicationContext ?: context
            manutencao.launch { aplicarTeto(app) }
        } else {
            aplicarTeto(context)
        }
    }

    private fun aplicarTeto(context: Context) {
        val tetoMb = runCatching { AppPrefs(context).tetoCacheAudioMb }
            .getOrDefault(CachePolicy.TETO_PADRAO_MB)
        runCatching { aparar(context, CachePolicy.tetoEmBytes(tetoMb)) }
    }

    /** Remove entradas publicadas e temporários da versão atual do cache. */
    fun clear(context: Context): Int {
        var n = 0
        dir(context)
            .listFiles { f ->
                f.name.startsWith(PREFIX) ||
                    (f.name.startsWith("tts_") && (f.name.endsWith(".tmp") || f.name.endsWith(".tmp.words.json")))
            }
            ?.forEach { if (it.delete()) n++ }
        return n
    }
}

private fun moverSidecarPalavras(origem: File, destino: File) {
    val sidecarTemp = NeuTtsWordMarks.sidecarDe(origem)
    if (!sidecarTemp.isFile) return
    val sidecarDestino = NeuTtsWordMarks.sidecarDe(destino)
    runCatching {
        Files.move(
            sidecarTemp.toPath(),
            sidecarDestino.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
    }.onFailure { sidecarTemp.delete() }
}

private fun apagarComSidecar(arquivo: File) {
    arquivo.delete()
    NeuTtsWordMarks.sidecarDe(arquivo).delete()
}
