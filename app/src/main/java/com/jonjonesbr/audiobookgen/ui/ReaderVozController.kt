package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.media.AudioManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.domain.pedidoDaAmostra
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.SecurePreferences
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.service.GuidedPlayerManager
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PARAGRAFOS_PREVIEW = 3
/** Teto de caracteres da amostra de voz (rb-40): a prévia fica curta mesmo com parágrafos longos. */
private const val MAX_CARACTERES_AMOSTRA = 300
/** Pontuação que fecha uma frase para cortar a amostra (rb-40). */
private const val PONTUACAO_FIM_DE_FRASE = ".!?…"
/** Abreviações (pt e es) cujo ponto não fecha frase: "Dr. Silva" não corta a amostra (rb-47). Sem caixa. */
private val ABREVIACOES_SEM_FIM_DE_FRASE = setOf(
    "sr", "sra", "dr", "dra", "prof", "profa", "p", "pág", "cap", "nº", "av", "st",
    "mr", "mrs", "ms", "ud", "uds",
)
private const val PREPARO_PARAGRAFOS_SEM_CAPITULO = 120
/** Teto da espera da prévia (rb-24): cobre o caso de a geração nunca baixar (síntese com exceção). */
private const val ESPERA_MAXIMA_DA_PREVIA_MS = 180_000L

/**
 * Faixa de parágrafos do "Preparar capítulo": começa no [inicioPedido] (limitado à lista) e termina no fim do
 * capítulo desse parágrafo; sem capítulo, vai [PREPARO_PARAGRAFOS_SEM_CAPITULO] parágrafos adiante. Só com
 * [paragrafos] não vazio.
 */
internal fun faixaDoPreparo(
    paragrafos: List<Paragrafo>,
    capitulos: List<Capitulo>,
    inicioPedido: Int,
): Pair<Int, Int> {
    val inicio = inicioPedido.coerceIn(0, paragrafos.lastIndex)
    val capitulo = capitulos.getOrNull(paragrafos[inicio].indiceCapitulo)
    val fim = (capitulo?.indiceParagrafoFim ?: (inicio + PREPARO_PARAGRAFOS_SEM_CAPITULO))
        .coerceIn(inicio, paragrafos.lastIndex)
    return inicio to fim
}

/**
 * Amostra da voz: junta até [quantos] parágrafos com texto, a partir de [inicio] (rb-31: o trecho atual, não o
 * começo do livro), e para em [maxCaracteres] (rb-40: prévia curta, que não dura minutos num romance). O início é
 * limitado à lista. Nulo quando não há texto útil (usa-se o texto padrão).
 */
internal fun textoDaAmostra(
    paragrafos: List<Paragrafo>?,
    inicio: Int,
    quantos: Int = PARAGRAFOS_PREVIEW,
    maxCaracteres: Int = MAX_CARACTERES_AMOSTRA,
): String? {
    val lista = paragrafos.orEmpty()
    if (lista.isEmpty()) return null
    val partida = inicio.coerceIn(0, lista.lastIndex)
    val textos = lista.asSequence()
        .drop(partida)
        .map { it.texto.trim() }
        .filter { it.isNotEmpty() }
        .take(quantos)
        .toList()
    return juntarAteOLimite(textos, maxCaracteres).takeIf { it.isNotBlank() }
}

/**
 * Junta os [textos] inteiros enquanto cabem em [maxCaracteres]. O primeiro que não cabe entra cortado no fim de
 * frase (ver [cortarNoFimDeFrase]), então um parágrafo que cabe inteiro sempre vai inteiro.
 */
private fun juntarAteOLimite(textos: List<String>, maxCaracteres: Int): String {
    var junto = ""
    for (texto in textos) {
        val candidato = if (junto.isEmpty()) texto else "$junto $texto"
        if (candidato.length > maxCaracteres) return cortarNoFimDeFrase(candidato, maxCaracteres)
        junto = candidato
    }
    return junto
}

/**
 * Corta [texto] em no máximo [maxCaracteres] caracteres, no último fim de frase que cabe (ponto, interrogação,
 * exclamação, reticências ou travessão fechando uma fala). Sem fim de frase, corta no último espaço e termina com
 * reticências. Texto que já cabe volta inteiro. Ponto de abreviação ou entre dígitos não conta (rb-47).
 */
internal fun cortarNoFimDeFrase(texto: String, maxCaracteres: Int): String {
    if (texto.length <= maxCaracteres) return texto
    val janela = texto.substring(0, maxCaracteres)
    val fim = janela.indices.lastOrNull { i -> i > 0 && fechaFrase(texto, i) }
    val espaco = janela.lastIndexOf(' ')
    return when {
        fim != null -> janela.substring(0, fim + 1)
        espaco > 0 -> janela.substring(0, espaco).trimEnd() + "…"
        else -> texto.substring(0, corteSemPartirCaractere(texto, maxCaracteres - 1)) + "…"
    }
}

/**
 * Diz se o caractere de índice [i] de [texto] fecha uma frase (ver [cortarNoFimDeFrase]). Travessão só conta quando
 * gruda na palavra anterior ("assim—"); o que abre uma fala vem depois de espaço. [i] precisa ser maior que zero.
 */
private fun fechaFrase(texto: String, i: Int): Boolean = when {
    texto[i] == '.' -> !pontoDeAbreviacaoOuNumero(texto, i)
    texto[i] in PONTUACAO_FIM_DE_FRASE -> true
    texto[i] == '—' -> !texto[i - 1].isWhitespace()
    else -> false
}

/**
 * Ponto entre dígitos ("3.5", "1.000") ou ponto que fecha uma abreviação conhecida ("Dr.", "pág."). Reticências
 * não entram: antes do ponto não há letra, logo a palavra é vazia e não é abreviação. [i] é maior que zero.
 */
private fun pontoDeAbreviacaoOuNumero(texto: String, i: Int): Boolean {
    if (texto[i - 1].isDigit() && texto.getOrNull(i + 1)?.isDigit() == true) return true
    var inicio = i
    while (inicio > 0 && texto[inicio - 1].isLetter()) inicio--
    return texto.substring(inicio, i).lowercase() in ABREVIACOES_SEM_FIM_DE_FRASE
}

/**
 * Voz e pronúncia do leitor: escolha de voz (e a voz recém-clonada), amostra, "Ouvir pronúncia" e dicionário de
 * pronúncias — extraído de [ReaderActivity] pra reduzir o tamanho do arquivo (rb-14). Padrão
 * do projeto: activity + viewModel + callbacks no construtor, sem acessar campos da Activity. Os lançadores de
 * clone e o VoiceSelectionDelegate da Activity só delegam para cá por lambda, porque registram lançadores no
 * construtor (antes de STARTED).
 *
 * Pausa da leitura guiada enquanto a pessoa ouve (rb-24): a pronúncia (uma palavra ou o dicionário) e a amostra de
 * voz pausam a guiada que estiver tocando e retomam depois, só se nada mexeu nela (regra em [PausaParaOuvir]).
 */
class ReaderVozController(
    private val activity: AppCompatActivity,
    private val viewModel: ReaderViewModel,
    private val audiobookViewModel: AudiobookViewModel,
    private val callbacks: Callbacks,
) {
    data class Callbacks(
        val obterCaminhoArquivo: () -> String,
        val obterGuidedPlayerManager: () -> GuidedPlayerManager?,
        /** Parágrafo em sincronia da narração ou o visível na tela; usado pela amostra de voz (rb-31). */
        val obterParagrafoAtual: () -> Int?,
        /** Primeiro parágrafo visível na tela, sem a guiada; a amostra usa se a pessoa rolou para longe (rb-34b). */
        val obterPrimeiroNaTela: () -> Int?,
        /** Pessoa rolou para longe da narração: a amostra segue a tela, não a guiada (rb-34). */
        val rolouParaLonge: () -> Boolean,
    )

    private val caminhoArquivo: String get() = callbacks.obterCaminhoArquivo()
    /** Nulo no modo "Ler sem áudio". Todo acesso trata o nulo. */
    private val guidedPlayerManager: GuidedPlayerManager? get() = callbacks.obterGuidedPlayerManager()
    // Lido só dentro dos métodos (não no construtor): o construtor pode rodar antes de a Activity estar pronta.
    private val appPrefs by lazy { AppPrefs(activity) }

    /** Segura a leitura guiada enquanto a pessoa ouve. Só guarda lambdas: a regra fica em [PausaParaOuvir]. */
    private val pausaParaOuvir = PausaParaOuvir(
        obterManager = { guidedPlayerManager?.let { GuidedPlaybackBridge.manager } },
        previewEmCurso = audiobookViewModel::previewEmCursoAgora,
        chamadaEmCurso = { emChamada() },
        estadoDaTela = { estadoDaTela(activity) },
    )

    /**
     * Ação "Ouvir" de todo o fluxo do dicionário: toca e segura a leitura em cada diálogo aberto (rb-24). Também
     * vai para o controller de personagens, que abre o mesmo dicionário e assim fica acompanhado do mesmo jeito.
     */
    internal val ouvirNoFluxo: OuvirNoFluxo =
        OuvirNoFluxo(tocar = ::ouvirPronuncia, aoMostrar = pausaParaOuvir::acompanhar)

    /** Chamada telefônica em curso (modo diferente de normal): a guiada não retoma por cima dela. */
    private fun emChamada(): Boolean {
        val modo = activity.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        return modo != AudioManager.MODE_NORMAL
    }

    /** Escolha de voz do leitor (lista de vozes ou voz recém-clonada): grava a voz e refaz o trecho atual. */
    fun selecionarVoz(voice: VoiceOption) {
        appPrefs.vozSelecionada = voice.id
        appPrefs.motorTts = voice.engine
        guidedPlayerManager?.registrarVozEscolhida(voice.id, voice.engine)

        val extraFoco = when {
            voice.engine == "gemini" && SecurePreferences.getGeminiKeys(activity).isNullOrBlank() ->
                "focar_chave_gemini"
            voice.engine == "elevenlabs" && SecurePreferences.getElevenLabsKey(activity).isNullOrBlank() ->
                "focar_chave_elevenlabs"
            voice.engine == "openai" &&
                !com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.estaConfigurado(appPrefs.openAiTtsUrl) ->
                "focar_config_openai"
            voice.engine == "azure" &&
                !com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
                    SecurePreferences.getAzureSpeechKey(activity),
                    appPrefs.azureSpeechRegion
                ) -> "focar_config_azure"
            else -> null
        }
        if (extraFoco != null) {
            activity.startActivity(Intent(activity, SettingsActivity::class.java).putExtra(extraFoco, true))
        }

        // Troca de voz refaz o trecho atual sem sair do modo manual: não é um pedido de ponto da narração.
        val guidedIndex = guidedPlayerManager?.state?.value?.index ?: -1
        if (guidedIndex >= 0) {
            // Segura em volta: o pararPreview solta a segurada da amostra, e sem esta a guiada retomaria a voz
            // antiga até a síntese da nova ficar pronta. Solta depois do play, que já mudou o contador de comandos,
            // então a regra não retoma (rb-24b).
            val segura = pausaParaOuvir.segurar()
            // Para a amostra que estiver tocando: a voz nova já vai narrar o trecho (rb-24).
            audiobookViewModel.pararPreview()
            guidedPlayerManager?.play(guidedIndex)
            segura.soltar()
        }
    }

    internal fun trechoAtual(): String? {
        // Começa no trecho que a pessoa está vendo ou ouvindo, não no começo do livro (rb-31).
        val rolouParaLonge = callbacks.rolouParaLonge()
        val inicio = indiceDoTrechoAtual(
            guidedPlayerManager?.state?.value?.index,
            rolouParaLonge,
        ) { if (rolouParaLonge) callbacks.obterPrimeiroNaTela() else callbacks.obterParagrafoAtual() }
        return textoDaAmostra(viewModel.textoEfetivo()?.paragrafos, inicio.coerceAtLeast(0))
    }

    /**
     * Amostra da voz escolhida na lista de vozes: gera um trecho do livro e avisa a fase (rb-29) até acabar. A guiada
     * pausa enquanto a amostra é gerada e toca, e retoma depois (rb-24). Sem chave do ElevenLabs não toca nada: não
     * segura.
     */
    fun ouvirAmostra(voice: VoiceOption, aoMudar: (FaseDaAmostra) -> Unit) {
        val avisoConfig = when {
            voice.engine == "elevenlabs" && SecurePreferences.getElevenLabsKey(activity).isNullOrBlank() ->
                R.string.toast_elevenlabs_configure_key
            voice.engine == "openai" &&
                !com.jonjonesbr.audiobookgen.tts.OpenAiCompatibleTtsEngine.estaConfigurado(appPrefs.openAiTtsUrl) ->
                R.string.toast_openai_configure
            voice.engine == "azure" &&
                !com.jonjonesbr.audiobookgen.tts.AzureSpeechTtsEngine.estaConfigurado(
                    SecurePreferences.getAzureSpeechKey(activity),
                    appPrefs.azureSpeechRegion
                ) -> R.string.toast_azure_configure
            else -> null
        }
        if (avisoConfig != null) {
            audiobookViewModel.pararPreview()
            Toast.makeText(activity, avisoConfig, Toast.LENGTH_LONG).show()
            aoMudar(FaseDaAmostra.PARADA)
            return
        }
        val segura = pausaParaOuvir.segurar()
        audiobookViewModel.pararPreview()
        val comparacao = activity.comparacaoAtual()
        activity.avisarRitmoDaComparacao(voice, comparacao)
        val chave = SecurePreferences.getGeminiKeys(activity)
        audiobookViewModel.prepararConfiguracoesPython(voice.engine, chave, appPrefs.pausaMs, caminhoArquivo)
        val amostra = pedidoDaAmostra(comparacao, appPrefs.ritmo) {
            trechoAtual() ?: VoiceCatalog.previewSampleText(voice)
        }
        // UNDISPATCHED: o finally solta a segurada mesmo com o escopo já cancelado (giro de tela).
        activity.lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val pedido = audiobookViewModel.gerarAmostra(
                    voice.id, amostra.ritmo, voice.engine, chave, amostra.texto, amostra.comparar
                )
                if (pedido == null) aoMudar(FaseDaAmostra.PARADA)
                else audiobookViewModel.acompanharAmostra(pedido, aoMudar, ESPERA_MAXIMA_DA_PREVIA_MS)
            } finally {
                segura.soltar()
            }
        }
    }

    /**
     * Para a amostra em curso: o ■ da lista e o sheet fechar com voz ativa (rb-29). A segurada solta no finally da
     * amostra, e a guiada retoma pela regra de [PausaParaOuvir].
     */
    fun pararAmostra() {
        audiobookViewModel.pararPreview()
    }

    /**
     * Toca [texto] (a pronúncia digitada) com a voz e o motor do livro. Segura a leitura guiada até a prévia acabar
     * (rb-24). A ordem importa: segurar antes do pararPreview, senão a espera da prévia anterior pode soltar a
     * segurada, levar o contador a zero e retomar por um instante.
     */
    fun ouvirPronuncia(texto: String) {
        // No "Ler sem áudio", uma prévia pedida explicitamente não precisa iniciar a leitura guiada.
        val (voz, motorSalvo) = guidedPlayerManager?.vozEMotorDoLivro()
            ?: GuidedBookPrefsStore.load(activity, caminhoArquivo)?.let { it.voz to it.motor }
            ?: appPrefs.motorTts.let { (appPrefs.vozSelecionada ?: VoiceCatalog.defaultFor(it).id) to it }
        val segura = pausaParaOuvir.segurar()
        val motor = VoiceCatalog.effectiveEngine(voz, motorSalvo)
        val chave = SecurePreferences.getGeminiKeys(activity)
        audiobookViewModel.pararPreview()
        audiobookViewModel.prepararConfiguracoesPython(motor, chave, appPrefs.pausaMs, caminhoArquivo)
        audiobookViewModel.ouvirTexto(voz, appPrefs.ritmo, motor, texto)
        soltarAoFimDaPrevia(segura)
    }

    /** Solta [segura] quando a prévia acabar (ou o teto estourar). UNDISPATCHED: roda mesmo com o escopo cancelado. */
    private fun soltarAoFimDaPrevia(segura: PausaParaOuvir.Segura) {
        activity.lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                aguardarFimDaPrevia()
            } finally {
                segura.soltar()
            }
        }
    }

    /** Espera a geração e a reprodução da prévia acabarem, com teto (rb-24). */
    private suspend fun aguardarFimDaPrevia() {
        withTimeoutOrNull(ESPERA_MAXIMA_DA_PREVIA_MS) { audiobookViewModel.previewEmCurso.first { !it } }
    }

    /** Dicionário de pronúncias do livro, com o botão de sugerir pronúncias por IA. */
    fun abrirDicionarioPronuncia() {
        PronunciationDialog.showManager(
            activity, caminhoArquivo, ouvirNoFluxo,
            onSugerirIa = {
                val paragrafos = viewModel.textoEfetivo()?.paragrafos?.map { it.texto }.orEmpty()
                PronunciationAiFlow.start(activity, paragrafos, caminhoArquivo)
            }
        )
    }

    /** Diálogo de uma palavra (toque longo): a guiada pausa enquanto o diálogo e o "Ouvir" estiverem abertos. */
    fun abrirPronunciaDaPalavra(palavra: String, frase: String?) {
        val previa = OuvirNoFluxo(::ouvirPronuncia, pausaParaOuvir::acompanhar, frase)
        PronunciationDialog.show(activity, palavra, caminhoDoLivro = caminhoArquivo, onOuvir = previa)
    }
}
