package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.player.AudioPlayerEngine
import com.jonjonesbr.audiobookgen.player.FabricaDePlayer
import com.jonjonesbr.audiobookgen.player.TimbreVoz
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Player da leitura guiada: o motor de áudio do trecho, a barra da sessão de mídia ([trechoNaSessao]) e a troca de
 * motor. Saiu do [GuidedPlayerManager], que continua dono de quando cada trecho começa e para; o que é de outro
 * assunto entra por [Callbacks].
 */
@Suppress("TooManyFunctions") // motor, barra da sessão e troca de motor: um assunto só
internal class PlayerDaGuiada(
    private val context: Context,
    private val appPrefs: AppPrefs,
    private val diagnostico: DiagnosticoDaGuiada,
    private val sequencia: SequenciaDeTrechos,
    private val callbacks: Callbacks
) {
    private companion object {
        // Mesma tag do GuidedPlayerManager de antes: os logs do player continuam saindo sob ela.
        const val TAG = "GuidedPlayerManager"
    }

    /** Ações de outros assuntos da leitura guiada que o player dispara (timbre, fim do trecho, erro). */
    @Suppress("LongParameterList")
    class Callbacks(
        val aplicarTimbre: () -> Unit,
        val indiceAtual: () -> Int,
        val sessaoVigente: () -> Boolean,
        val aoFalharTrecho: () -> Unit,
        val erroDoTrecho: () -> Unit,
        val trechoTerminou: () -> Unit,
        val fimDoAudio: () -> Unit
    )

    private var playerEngine: AudioPlayerEngine? = null

    // O player avisou erro no trecho atual (arquivo inválido, falha do decodificador): o laço não espera um fim
    // que não vem, a tela não volta a mostrar "tocando" e "tocar" recomeça o parágrafo em vez de retomar.
    @Volatile var trechoFalhou = false

    private var eventosDoTrecho = 0L

    // Velocidade efetiva passada ao play() do trecho atual (a que a barra anima).
    private var velocidadeDoTrecho = 1f

    // Trecho do player para a barra da notificação (rb-41). Não vai no GuidedState: esse emite a cada tique e a
    // sessão só precisa saber quando o trecho começa, para, troca de velocidade ou termina.
    private val _trechoNaSessao = MutableStateFlow<TrechoNaSessao?>(null)
    val trechoNaSessao: StateFlow<TrechoNaSessao?> = _trechoNaSessao.asStateFlow()

    /** Motor de áudio atual, ou null antes do primeiro motor e depois de liberar. */
    val motor: AudioPlayerEngine? get() = playerEngine

    /** Motor de áudio em uso (para o diagnóstico da síntese), ou null sem motor. */
    fun motorEmUso(): String? = playerEngine?.motorEmUso

    fun estaTocando(): Boolean = playerEngine?.isPlaying() == true

    /** Publica a leitura atual do player na sessão de mídia. Só nos eventos, nunca no tique de 50 ms. */
    fun publicarTrecho(tocando: Boolean = estaTocando(), terminou: Boolean = false) {
        val engine = playerEngine ?: return
        // Trecho com erro: o motor já está em Error e cada leitura posta MEDIA_ERROR de novo, que chamaria o
        // listener de erro outra vez (laço na main thread). Congela o trecho anterior com velocidade 0, sem ler.
        val leitura = if (trechoFalhou) {
            LeituraDoPlayer(duracaoMs = 0, posicaoMs = 0, tocando = false, velocidade = 0f)
        } else {
            LeituraDoPlayer(engine.getDuration(), engine.getCurrentPosition(), tocando, velocidadeDoTrecho, terminou)
        }
        _trechoNaSessao.value = trechoLido(
            leitura,
            _trechoNaSessao.value,
            ++eventosDoTrecho,
            SystemClock.elapsedRealtime()
        )
    }

    /** Toca um trecho e publica o início dele na sessão. Falha do player já foi publicada pelo listener de erro. */
    fun tocarTrecho(audioFile: File, velocidade: Float, texto: String? = null) {
        velocidadeDoTrecho = velocidade
        // APK de teste: copia o áudio que vai tocar para Download/LylyDiag, para ouvi-lo fora do app e analisá-lo.
        com.jonjonesbr.audiobookgen.util.DiagnosticoSintese.exportarAudio(
            context, audioFile, "p${callbacks.indiceAtual()}", texto
        )
        val player = playerEngine
        diagnostico.trechoVaiComecar()
        player?.play(audioFile, velocidade)
        if (!trechoFalhou) {
            // Ambos os players iniciam no play() síncrono, inclusive no caminho de reserva.
            diagnostico.trechoComecou(temPlayer = player != null)
            publicarTrecho(tocando = true)
        }
    }

    /**
     * Toca o trecho, espera o fim dele e só então devolve. [aoIniciar] roda se o trecho começou a tocar. Devolve
     * false se o player falhou. A espera da oração tem de estar criada antes (ver [SequenciaDeTrechos.criarEspera]).
     */
    suspend fun tocarEAguardarFim(audioFile: File, velocidade: Float, texto: String?, aoIniciar: () -> Unit): Boolean {
        trechoFalhou = false
        tocarTrecho(audioFile, velocidade, texto)
        if (!trechoFalhou) {
            aoIniciar()
            sequencia.aguardarFim()
        }
        return !trechoFalhou
    }

    /** A velocidade ao vivo mudou: a barra só anda na velocidade nova a partir de agora (rb-41). */
    fun registrarVelocidade(velocidade: Float) {
        velocidadeDoTrecho = velocidade
        if (estaTocando()) publicarTrecho(tocando = true)
    }

    /** Ajusta a velocidade do motor ao vivo; falha só vai para o log. */
    @Suppress("TooGenericExceptionCaught")
    fun aplicarVelocidade(velocidade: Float) {
        try {
            playerEngine?.setPlaybackSpeed(velocidade)
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao aplicar velocidade guiada", e)
        }
    }

    /** Timbre novo na voz que está tocando. */
    fun aplicarTimbreNoMotor(timbre: TimbreVoz) {
        playerEngine?.setTimbre(timbre)
    }

    /** Volume do fade da soneca no motor atual; falha só vai para o log. */
    @Suppress("TooGenericExceptionCaught")
    fun aplicarFadeDaSoneca(fator: Float) {
        try {
            playerEngine?.setVolume(fator)
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao aplicar o fade da soneca", e)
        }
    }

    fun pausar() {
        playerEngine?.pause()
    }

    fun retomar() {
        playerEngine?.resume()
    }

    fun parar() {
        playerEngine?.stop()
    }

    /** Sessão encerrada: a próxima começa sem a duração deste trecho. */
    fun limparTrecho() {
        _trechoNaSessao.value = null
    }

    /** Libera o motor atual (fim do GuidedPlayerManager). */
    fun liberar() {
        playerEngine?.release()
        playerEngine = null
    }

    /** Troca o motor de áudio do trecho (ver o comentário dentro da função). */
    fun iniciarMotor() {
        // Congela a barra na posição real antes de trocar o motor (o player antigo ainda responde aqui).
        publicarTrecho(tocando = false)
        playerEngine?.release()
        // A preferência é lida aqui, a cada motor novo: a troca não acontece no meio de um trecho.
        playerEngine = FabricaDePlayer.criar(context, appPrefs.playerAudioTrack)
        callbacks.aplicarTimbre()
        // Motor novo a cada parágrafo: herda o volume do fade da soneca em curso (o motor novo começaria em 1.0).
        if (callbacks.sessaoVigente()) playerEngine?.setVolume(SleepTimerManager.volumeFactor.value)
        val playerDaGeracao = playerEngine
        playerDaGeracao?.setCompletionListener {
            // Proteção defensiva (não há falha vista em produção): o fim de um áudio não pode republicar o trecho
            // nem avançar a leitura quando a sessão já foi encerrada (stop() zera o índice) ou quando o player
            // é de outra geração (cada play() cria um player novo, e o antigo pode terminar depois).
            if (callbacks.indiceAtual() < 0 || playerEngine !== playerDaGeracao) return@setCompletionListener
            callbacks.trechoTerminou()
            // O trecho acabou: a barra fica no fim, inclusive na pausa entre frases e na síntese da próxima.
            publicarTrecho(tocando = false, terminou = true)
            // Modo oração: o fim do áudio da oração acorda o loop para tocar a próxima
            // (em vez de avançar o parágrafo, que só acontece com a sequência completa).
            callbacks.fimDoAudio()
        }
        playerDaGeracao?.setErrorListener { erroCru ->
            if (playerEngine === playerDaGeracao) diagnostico.invalidar()
            Log.e(TAG, "Player error: $erroCru")
            CrashLogWriter.log(null, "GuidedPlayerManager.playerError", message = erroCru)
            trechoFalhou = true
            callbacks.aoFalharTrecho()
            publicarTrecho(tocando = false)
            // O texto cru do player fica só no log; a barra mostra uma mensagem traduzida (ver erroDoTrecho).
            callbacks.erroDoTrecho()
        }
    }
}
