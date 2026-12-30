package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.tts.MotorTts
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.InicioRapidoEdge
import com.jonjonesbr.audiobookgen.util.PalavraSincronizada
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** O que o parágrafo inteiro (sem orações) precisa para tocar. Voz e motor já foram resolvidos pelo GPM. */
internal data class PedidoDeParagrafoInteiro(
    val index: Int,
    val paragraphText: String,
    val voz: String,
    val vozNarrador: String,
    val ritmo: Int,
    val speedVal: Float,
    val motorEfetivo: String,
    val motorEfetivoNarrador: String,
    val synthesizer: TtsSynthesizer,
    val ehVozDePersonagem: Boolean,
    val perfilPersonagem: PerfilVozPersonagem?
)

/**
 * Toca um parágrafo como unidade única: prefetch pronto, início rápido do Edge, síntese (com volta ao narrador
 * quando a voz do personagem falha) e a reprodução. Saiu do [GuidedPlayerManager], que segue dono do job, da
 * geração e do try/catch; aqui ficam as mesmas ações, na mesma ordem.
 */
internal class ReproducaoDeParagrafoInteiro(
    private val context: Context,
    private val diagnostico: DiagnosticoDaGuiada,
    private val callbacks: Callbacks
) {
    private companion object {
        // Mesma tag do GuidedPlayerManager de antes: os logs deste caminho continuam saindo sob ela.
        const val TAG = "GuidedPlayerManager"
    }

    /** Ações do GuidedPlayerManager (prefetch, player, perfil, estado e o início rápido) usadas neste caminho. */
    @Suppress("LongParameterList")
    class Callbacks(
        val multiplicadorVelocidade: () -> Float,
        val buscarPrefetch: (indice: Int, voz: String, ritmo: Int, textHash: Int) -> String?,
        val inicioRapido: suspend (PedidoInicioRapido) -> Unit,
        val criarSintetizador: (motor: String) -> TtsSynthesizer,
        val fatorDoPersonagem: (perfil: PerfilVozPersonagem?) -> Float,
        val fatorDoTexto: (texto: String) -> Float,
        val definirVelocidadeBase: (speedVal: Float) -> Unit,
        val definirPalavras: (palavras: List<PalavraSincronizada>) -> Unit,
        val aguardarRetomada: suspend () -> Unit,
        val tocarTrecho: (arquivo: File, velocidade: Float, texto: String) -> Unit,
        val trechoFalhou: () -> Boolean,
        val marcarTocando: () -> Unit,
        val agendarProximoComNarrador: (ritmo: Int) -> Unit,
        val estadoDeErro: (indice: Int, mensagem: String) -> Unit
    )

    /** Toca o parágrafo inteiro. Erro de síntese ou de arquivo vira mensagem no estado; o cancelamento sobe. */
    suspend fun tocar(pedido: PedidoDeParagrafoInteiro) {
        val textHash = pedido.paragraphText.hashCode()
        val cachedPrefetch = callbacks.buscarPrefetch(pedido.index, pedido.voz, pedido.ritmo, textHash)

        val divisaoInicioRapido = if (pedido.motorEfetivo == MotorTts.EDGE.id && cachedPrefetch == null) {
            InicioRapidoEdge.dividir(pedido.paragraphText)
        } else {
            null
        }
        if (divisaoInicioRapido != null) {
            callbacks.inicioRapido(
                PedidoInicioRapido(
                    pedido.index,
                    pedido.paragraphText,
                    divisaoInicioRapido,
                    pedido.voz,
                    pedido.ritmo,
                    pedido.speedVal,
                    pedido.synthesizer,
                    pedido.perfilPersonagem
                )
            )
            return
        }

        val audioPath = cachedPrefetch ?: withContext(Dispatchers.IO) {
            pedido.synthesizer.synthesize(pedido.paragraphText, pedido.voz, pedido.ritmo)
                ?: if (pedido.ehVozDePersonagem) {
                    Log.w(TAG, "Voz do personagem indisponível; usando narrador no parágrafo ${pedido.index}")
                    callbacks.criarSintetizador(pedido.motorEfetivoNarrador)
                        .synthesize(pedido.paragraphText, pedido.vozNarrador, pedido.ritmo)
                } else {
                    null
                }
        }

        if (audioPath != null) {
            val audioFile = File(audioPath)
            if (audioFile.exists()) {
                tocarArquivo(pedido, audioPath, audioFile, cachedPrefetch != null)
            } else {
                diagnostico.invalidar()
                callbacks.estadoDeErro(pedido.index, context.getString(R.string.erro_arquivo_audio_nao_encontrado))
            }
        } else {
            // synthesize() retornou null sem lançar exceção (ex.: timeout do motor,
            // voz não encontrada) — registra mesmo assim, senão a causa raiz só aparece
            // no logcat e nunca chega ao arquivo de log que o usuário consegue enviar.
            diagnostico.invalidar()
            val motivo = pedido.synthesizer.ultimoErro() ?: "motivo desconhecido"
            CrashLogWriter.log(
                null, "play",
                "Falha ao sintetizar: index=${pedido.index}, voz=${pedido.voz}, motor=${pedido.motorEfetivo}, " +
                    "motivo=$motivo"
            )
            callbacks.estadoDeErro(pedido.index, context.getString(TtsErrorMapper.toUserMessageRes(motivo)))
        }
    }

    /** Arquivo pronto: palavras, velocidade, timbre e o trecho tocando; depois marca o estado e prepara o próximo. */
    private suspend fun tocarArquivo(
        pedido: PedidoDeParagrafoInteiro,
        audioPath: String,
        audioFile: File,
        veioDoPrefetch: Boolean
    ) {
        Log.d(TAG, "Playing paragraph ${pedido.index}: $audioPath")
        callbacks.definirPalavras(carregarPalavrasEdge(pedido.motorEfetivo, audioFile, pedido.paragraphText, 0))
        callbacks.definirVelocidadeBase(pedido.speedVal)
        callbacks.aguardarRetomada()
        val fatorFala = if (pedido.ehVozDePersonagem) {
            callbacks.fatorDoPersonagem(pedido.perfilPersonagem)
        } else {
            callbacks.fatorDoTexto(pedido.paragraphText)
        }
        callbacks.tocarTrecho(
            audioFile, pedido.speedVal * callbacks.multiplicadorVelocidade() * fatorFala, pedido.paragraphText
        )
        // Erro ao começar o trecho: o estado já mostra o erro; não sobrescreve com "tocando".
        if (callbacks.trechoFalhou()) return
        diagnostico.inicioDeParagrafo("unico", if (veioDoPrefetch) "pronto" else "direta")
        // currentIndex, não o argumento: se o texto foi trocado (bruto → limpo) durante a síntese,
        // o índice foi remapeado e o marcador tem de seguir o parágrafo que está tocando.
        callbacks.marcarTocando()
        // Unidade única local não passa pelo loop de orações: inicia aqui
        // o mesmo handoff, aproveitando o áudio atual para preparar o próximo.
        callbacks.agendarProximoComNarrador(pedido.ritmo)
    }
}
