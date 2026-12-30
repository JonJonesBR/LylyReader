package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import com.jonjonesbr.audiobookgen.domain.NavegacaoCapitulos
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.player.FabricaDePlayer
import com.jonjonesbr.audiobookgen.util.DiagnosticoSintese

/**
 * Diagnóstico da narração guiada (APK de teste): marcas de tempo do parágrafo e do trecho, medidas da
 * transição entre parágrafos e o registro da configuração. Saiu do [GuidedPlayerManager]; com o diagnóstico
 * desligado, nada aqui mede.
 */
@Suppress("TooManyFunctions") // marcas, medidas e registros do diagnóstico: um assunto só
internal class DiagnosticoDaGuiada(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val callbacks: Callbacks
) {
    /** O que o diagnóstico lê da leitura ao vivo. Só lambdas, avaliadas a cada uso. */
    @Suppress("LongParameterList")
    class Callbacks(
        val indiceAtual: () -> Int,
        val geracaoAtual: () -> Int,
        val comandosAtuais: () -> Long,
        val vozEMotorAtual: () -> Pair<String, String>,
        val velocidadeAtual: () -> Float,
        val paragrafosAtuais: () -> List<Paragrafo>,
        val ajustesDeAudio: () -> PerfilAudioLivro
    )

    companion object {
        /** Nanossegundos por milissegundo: as marcas ficam em ns, o registro sai em ms. */
        internal const val NS_POR_MS_DIAGNOSTICO = 1_000_000L
    }

    private val transicoesDaNarracao: TransicoesDaNarracao? =
        if (DiagnosticoSintese.ativo(context)) TransicoesDaNarracao() else null

    // Marcas de tempo do diagnóstico (APK de teste): quando o parágrafo foi pedido e quando o anterior acabou.
    private var inicioDoPlayNs = 0L
    private var fimDoParagrafoAnteriorNs = 0L
    private var configDaLeituraRegistrada = false
    private var inicioDoTrechoNs: Long? = null
    private var fimDoTrechoNs: Long? = null
    private var configDaTransicao: ConfigDaTransicao? = null
    private var capitulosDaTransicao: List<Capitulo> = emptyList()

    private data class ConfigDaTransicao(
        val vozEMotor: Pair<String, String>,
        val ritmo: Int,
        val velocidade: Float,
        val estilo: EstiloDeRitmo
    )

    /** Ajustes que mudam a velocidade, a voz ou a pausa: a medida em curso deixa de valer. */
    fun invalidar() {
        transicoesDaNarracao?.invalidar()
    }

    /** Parar, trocar de livro ou de arquivo: zera a medida em curso. */
    fun reiniciar() {
        transicoesDaNarracao?.reiniciar()
    }

    /** Antes de trocar a lista de parágrafos: se o texto ou os capítulos mudaram, a medida em curso não vale. */
    fun atualizarCapitulos(novosParagrafos: List<Paragrafo>, capitulos: List<Capitulo>) {
        val transicoes = transicoesDaNarracao ?: return
        val mudou = novosParagrafos != callbacks.paragrafosAtuais() || capitulos != capitulosDaTransicao
        if (mudou) transicoes.invalidar()
        capitulosDaTransicao = capitulos
    }

    /** Desde a última conferência, a voz/motor, o ritmo, a velocidade ou o estilo mudaram: a medida não vale. */
    fun conferirConfig() {
        val transicoes = transicoesDaNarracao ?: return
        val atual = ConfigDaTransicao(
            callbacks.vozEMotorAtual(), appPrefs.ritmo, callbacks.velocidadeAtual(), appPrefs.estiloDeRitmo
        )
        if (configDaTransicao != atual) transicoes.invalidar()
        configDaTransicao = atual
    }

    /** Um parágrafo vai começar: prepara a medida com o jeito de começar ([automatico] ou salto de capítulo). */
    fun preparar(automatico: Boolean, saltoDeCapitulo: Boolean) {
        val transicoes = transicoesDaNarracao ?: return
        conferirConfig()
        transicoes.preparar(posicaoDaNarracao(), automatico, saltoDeCapitulo)
    }

    /** O trecho vai começar: zera as duas marcas do trecho anterior. */
    fun trechoVaiComecar() {
        fimDoTrechoNs = null
        inicioDoTrechoNs = null
    }

    /** O trecho começou a tocar. A marca só vale com o diagnóstico ligado e um player de fato. */
    fun trechoComecou(temPlayer: Boolean) {
        if (transicoesDaNarracao != null && temPlayer) inicioDoTrechoNs = System.nanoTime()
    }

    /** O trecho acabou de tocar: a marca de fim vale para a medida da pausa. */
    fun trechoTerminou() {
        if (transicoesDaNarracao != null) fimDoTrechoNs = System.nanoTime()
    }

    /** O parágrafo foi pedido: marca o começo do custo de tocar. */
    fun playComecou() {
        inicioDoPlayNs = System.nanoTime()
    }

    /** O parágrafo acabou: marca o fim do anterior, para medir a virada. */
    fun paragrafoTerminou() {
        fimDoParagrafoAnteriorNs = System.nanoTime()
    }

    /** Fim do trecho antes da pausa planejada: fecha a medida da transição. */
    fun fimAntesDaPausa(pausaPlanejadaMs: Int?) {
        val transicoes = transicoesDaNarracao ?: return
        val fimNs = fimDoTrechoNs ?: return
        conferirConfig()
        transicoes.terminar(posicaoDaNarracao(), fimNs, pausaPlanejadaMs)
    }

    /** O parágrafo começou a tocar: mede a transição desde o fim do anterior e registra a medida. */
    fun transicaoDeParagrafo(origem: String) {
        val inicioNs = inicioDoTrechoNs ?: return
        conferirConfig()
        val medida = transicoesDaNarracao?.iniciar(posicaoDaNarracao(), inicioNs) ?: return
        val campos: List<Pair<String, Any?>> = listOf(
            "tipo" to medida.tipo.id, "intervalo_ms" to medida.intervaloMs,
            "pausa_ms" to medida.pausaMs, "origem" to origem
        ) + listOfNotNull(medida.excessoMs?.let { "excesso_ms" to it })
        DiagnosticoSintese.registrarCampos(context, "guiada.transicao", campos)
    }

    /**
     * Diagnóstico: o parágrafo começou a tocar. [caminho] é o jeito de tocar (oracoes ou unico) e [origem] diz se o
     * áudio já estava pronto ou foi sintetizado na hora. `desde_play_ms` é o custo de começar; `desde_fim_ms` é o
     * tempo desde o avanço do parágrafo anterior, que já vem depois da pausa final: é só o custo da virada,
     * sem a pausa.
     */
    fun inicioDeParagrafo(caminho: String, origem: String) {
        val agora = System.nanoTime()
        transicaoDeParagrafo(origem)
        val desdeFimMs = if (fimDoParagrafoAnteriorNs > 0L) {
            (agora - fimDoParagrafoAnteriorNs) / NS_POR_MS_DIAGNOSTICO
        } else {
            null
        }
        DiagnosticoSintese.registrar(
            context, "guiada.inicio",
            "paragrafo" to callbacks.indiceAtual(), "caminho" to caminho, "origem" to origem,
            "desde_play_ms" to (agora - inicioDoPlayNs) / NS_POR_MS_DIAGNOSTICO, "desde_fim_ms" to desdeFimMs
        )
    }

    /** Diagnóstico: as opções que mudam a velocidade, o tom ou a pausa do áudio, uma vez por leitura. */
    fun configDaLeituraUmaVez(voz: String, motor: String) {
        if (configDaLeituraRegistrada) return
        configDaLeituraRegistrada = true
        val audio = callbacks.ajustesDeAudio()
        DiagnosticoSintese.registrar(
            context, "guiada.config",
            "voz" to voz, "motor" to motor, "ritmo" to appPrefs.ritmo, "velocidade" to callbacks.velocidadeAtual(),
            "passos" to appPrefs.supertonicSteps, "passosPocket" to appPrefs.pocketPassos,
            "estiloRitmo" to appPrefs.estiloDeRitmo.id, "fatorRitmo" to appPrefs.estiloDeRitmo.fator,
            "dialogosVivos" to appPrefs.dialogosVivos, "tom" to audio.tomMeiosTons,
            "tomFalas" to audio.tomNasFalasMeiosTons, "agudosDb" to audio.agudosDb,
            "player" to FabricaDePlayer.nome(appPrefs.playerAudioTrack)
        )
    }

    private fun posicaoDaNarracao(): PosicaoDaNarracao {
        val indiceAtual = callbacks.indiceAtual()
        val indice = NavegacaoCapitulos.indiceDoCapitulo(capitulosDaTransicao, indiceAtual)
        // O índice no parágrafo pode ter vindo do valor padrão 0 da extração. Exige um intervalo conhecido.
        val intervalo = capitulosDaTransicao.getOrNull(indice)
        val capitulo = indice.takeIf { intervalo != null && indiceAtual <= intervalo.indiceParagrafoFim }
        return PosicaoDaNarracao(indiceAtual, capitulo, callbacks.geracaoAtual(), callbacks.comandosAtuais())
    }
}
