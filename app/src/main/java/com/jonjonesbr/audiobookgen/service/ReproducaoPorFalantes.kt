package com.jonjonesbr.audiobookgen.service

import android.content.Context
import android.util.Log
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionResult
import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import com.jonjonesbr.audiobookgen.util.TtsErrorMapper
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal data class PedidoPorFalantes(
    val segments: List<VoiceAssignedSegment>,
    val paragraphText: String,
    val narratorVoice: String,
    val fallbackEngine: String,
    val ritmo: Int,
    val speedVal: Float,
    val paragraphIndex: Int = -1
)

internal data class SegmentoParaReproduzir(
    val inicio: Int,
    val tamanho: Int,
    val arquivo: File,
    val speedVal: Float,
    val perfilVoz: PerfilVozPersonagem? = null
)

/**
 * Toca as falas de um parágrafo com múltiplas vozes atribuídas, preparando o próximo segmento
 * enquanto o atual toca. O índice e o destaque continuam no nível do parágrafo.
 */
internal class ReproducaoPorFalantes(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val callbacks: Callbacks
) {
    private companion object {
        const val TAG = "ReproducaoPorFalantes"
    }

    private class EstadoDaReproducao(
        var nextSynthesis: Deferred<String?>? = null,
        var textCursor: Int = 0
    )

    @Suppress("LongParameterList")
    class Callbacks(
        val geracaoAtual: () -> Int,
        val entrarModoOracoes: (paragrafoChars: Int) -> Unit,
        val sairModoOracoes: (minhaGeracao: Int) -> Unit,
        val criarSintetizador: (motor: String) -> TtsSynthesizer,
        val reproduzirSegmento: suspend (SegmentoParaReproduzir, () -> Unit) -> Boolean,
        val aoIniciarPrimeiroSegmento: (speedVal: Float) -> Unit,
        val pausaDepoisDoSegmento: (
            textoSegmento: String,
            textoParagrafo: String,
            ultimo: Boolean,
            speedVal: Float
        ) -> Int,
        val aoPlanejarPausaFinal: (Int) -> Unit,
        val publicarErro: (mensagem: String) -> Unit,
        val aoConcluirParagrafo: () -> Unit,
        val consumirPrimeiroSegmento: (indice: Int, voz: String, ritmo: Int, texto: String) -> PrefetchedAudio? =
            { _, _, _, _ -> null },
        val aoIniciarUltimoSegmento: (ritmo: Int) -> Unit = {}
    )

    @Volatile
    private var speakerAttribution: SpeakerAttributionResult? = null

    @Volatile
    var vozesAtivas: Boolean = true

    fun definirAtribuicao(result: SpeakerAttributionResult?) {
        speakerAttribution = result
    }

    /**
     * Plano do parágrafo quando há ao menos um segmento com voz diferente do narrador
     * (seja fala única inteira de um personagem ou parágrafo misto com vários segmentos).
     */
    fun planoDoParagrafo(indice: Int, vozNarrador: String): List<VoiceAssignedSegment>? {
        if (!vozesAtivas) return null
        val plano = speakerAttribution?.voicePlan(indice, vozNarrador)
        return plano?.takeIf {
            it.isNotEmpty() && it.any { segmento ->
                segmento.voiceId != vozNarrador || segmento.voiceProfile?.ativo == true
            }
        }
    }

    /** Voz do personagem quando o parágrafo inteiro pertence a um único personagem. */
    fun vozUnicaDePersonagem(indice: Int, vozNarrador: String): String? =
        planoDoParagrafo(indice, vozNarrador)?.singleOrNull()?.voiceId?.takeIf { it != vozNarrador }

    /** Plano para parágrafo com múltiplos segmentos onde ao menos um usa voz diferente do narrador. */
    fun planoMultiVoz(indice: Int, vozNarrador: String): List<VoiceAssignedSegment>? =
        planoDoParagrafo(indice, vozNarrador)?.takeIf { it.size > 1 }

    suspend fun tocar(pedido: PedidoPorFalantes) {
        currentCoroutineContext().ensureActive()
        val minhaGeracao = callbacks.geracaoAtual()
        callbacks.entrarModoOracoes(pedido.paragraphText.length.coerceAtLeast(1))
        val narrador = callbacks.criarSintetizador(pedido.fallbackEngine)
        val estado = EstadoDaReproducao()
        var concluiu = true
        try {
            for (position in pedido.segments.indices) {
                currentCoroutineContext().ensureActive()
                if (!executarSegmento(position, pedido, narrador, estado)) {
                    concluiu = false
                    break
                }
            }
        } finally {
            estado.nextSynthesis?.cancel()
            callbacks.sairModoOracoes(minhaGeracao)
        }
        if (concluiu) callbacks.aoConcluirParagrafo()
    }

    private suspend fun executarSegmento(
        position: Int,
        pedido: PedidoPorFalantes,
        narrador: TtsSynthesizer,
        estado: EstadoDaReproducao
    ): Boolean {
        val segment = pedido.segments[position]
        val synthesizer = sintetizadorParaSegmento(segment.voiceId, pedido, narrador, callbacks.criarSintetizador)
        val pending = estado.nextSynthesis
        estado.nextSynthesis = null
        val preSintetizado = if (position == 0 && pedido.paragraphIndex >= 0) {
            callbacks.consumirPrimeiroSegmento(pedido.paragraphIndex, segment.voiceId, pedido.ritmo, segment.text)
                ?.path
        } else {
            null
        }
        val synthesizedPath = pending?.await() ?: preSintetizado ?: withContext(Dispatchers.IO) {
            synthesizer.synthesize(segment.text, segment.voiceId, pedido.ritmo)
        }
        estado.nextSynthesis = agendarProximoSegmento(position, pedido, narrador)

        val audioFile = resolverArquivoComFallback(position, synthesizedPath, pedido, narrador)
        if (audioFile == null || !audioFile.exists()) {
            reportarErroSegmento(position, pedido, synthesizer, narrador)
            return false
        }

        val inicio = pedido.paragraphText.indexOf(segment.text, estado.textCursor)
            .let { if (it >= 0) it else estado.textCursor }
        val tamanho = segment.text.length
        estado.textCursor = (inicio + tamanho).coerceAtMost(pedido.paragraphText.length)

        val segmento = SegmentoParaReproduzir(inicio, tamanho, audioFile, pedido.speedVal, segment.voiceProfile)
        return reproduzirEPausar(position, segmento, pedido)
    }

    private fun agendarProximoSegmento(
        position: Int,
        pedido: PedidoPorFalantes,
        narrador: TtsSynthesizer
    ): Deferred<String?>? {
        val next = pedido.segments.getOrNull(position + 1) ?: return null
        val nextSynthesizer = sintetizadorParaSegmento(next.voiceId, pedido, narrador, callbacks.criarSintetizador)
        return coroutineScope.async(Dispatchers.IO) {
            nextSynthesizer.synthesize(next.text, next.voiceId, pedido.ritmo)
        }
    }

    private suspend fun resolverArquivoComFallback(
        position: Int,
        caminhoInicial: String?,
        pedido: PedidoPorFalantes,
        narrador: TtsSynthesizer
    ): File? {
        val segment = pedido.segments[position]
        val audioPath = if (caminhoInicial == null && segment.voiceId != pedido.narratorVoice) {
            Log.w(TAG, "Voz do personagem indisponível; usando narrador para o segmento $position")
            withContext(Dispatchers.IO) {
                narrador.synthesize(segment.text, pedido.narratorVoice, pedido.ritmo)
            }
        } else {
            caminhoInicial
        }
        return audioPath?.let(::File)
    }

    private fun reportarErroSegmento(
        position: Int,
        pedido: PedidoPorFalantes,
        synthesizer: TtsSynthesizer,
        narrador: TtsSynthesizer
    ) {
        val segment = pedido.segments[position]
        val motivo = synthesizer.ultimoErro() ?: narrador.ultimoErro() ?: "motivo desconhecido"
        CrashLogWriter.log(
            null,
            "play.speaker_segments",
            "Falha ao sintetizar segmento $position/${pedido.segments.size}, voz=${segment.voiceId}, motivo=$motivo"
        )
        callbacks.publicarErro(context.getString(TtsErrorMapper.toUserMessageRes(motivo)))
    }

    private suspend fun reproduzirEPausar(
        position: Int,
        segmento: SegmentoParaReproduzir,
        pedido: PedidoPorFalantes
    ): Boolean {
        val tocou = callbacks.reproduzirSegmento(segmento) {
            if (position == 0) callbacks.aoIniciarPrimeiroSegmento(pedido.speedVal)
            if (position == pedido.segments.lastIndex) callbacks.aoIniciarUltimoSegmento(pedido.ritmo)
        }
        if (!tocou) return false
        val segment = pedido.segments[position]
        val pausaMs = callbacks.pausaDepoisDoSegmento(
            segment.text,
            pedido.paragraphText,
            position == pedido.segments.lastIndex,
            pedido.speedVal
        )
        if (position == pedido.segments.lastIndex) callbacks.aoPlanejarPausaFinal(pausaMs)
        if (pausaMs > 0) delay(pausaMs.toLong())
        return true
    }
}

/** Perfil de timbre/entonação quando o parágrafo inteiro pertence a um único personagem personalizado. */
internal fun ReproducaoPorFalantes.perfilUnicoDePersonagem(
    indice: Int,
    vozNarrador: String
): PerfilVozPersonagem? = planoDoParagrafo(indice, vozNarrador)?.singleOrNull()?.voiceProfile?.takeIf { it.ativo }

private fun sintetizadorParaSegmento(
    voiceId: String,
    pedido: PedidoPorFalantes,
    narrador: TtsSynthesizer,
    criarSintetizador: (motor: String) -> TtsSynthesizer
): TtsSynthesizer {
    if (voiceId == pedido.narratorVoice) return narrador
    val engine = VoiceCatalog.effectiveEngine(voiceId, pedido.fallbackEngine)
    return criarSintetizador(engine)
}
