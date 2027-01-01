package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.VoiceAssignedSegment
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import com.jonjonesbr.audiobookgen.util.VoiceCatalog

/** Motores que tocam o parágrafo como sequência de orações (pipeline de orações da leitura guiada). */
internal fun usaPipelineDeOracoes(engine: String): Boolean =
    engine == "kokoro" || engine == "onnx" || engine == "pocket" ||
        engine == "phonon" || engine == "moss" || engine == "zonos" || engine == "pokka" || engine == "neutts"

/**
 * Unidades (texto, voz) que a leitura guiada sintetiza para cada parágrafo: as mesmas de play(), para o preparo do
 * capítulo pegar o cache certo. Saiu do [GuidedPlayerManager]; só lê o que recebe por [Callbacks].
 */
internal class UnidadesDaGuiada(private val callbacks: Callbacks) {
    /** O que a montagem lê da leitura ao vivo. Só lambdas, avaliadas a cada uso. */
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val vozEMotorAtual: () -> Pair<String, String>,
        val planoMultiVoz: (indice: Int, vozNarrador: String) -> List<VoiceAssignedSegment>?,
        val vozUnicaDePersonagem: (indice: Int, vozNarrador: String) -> String?,
        val oracoesDoParagrafo: (texto: String, voz: String) -> List<OracaoGuia>
    )

    /** Unidades (texto, voz) que [play] sintetizaria para o parágrafo [index] com a voz [voz]. */
    @Suppress("ReturnCount")
    private fun unidadesDoParagrafo(index: Int, voz: String, motorEfetivo: String): List<Pair<String, String>> {
        val texto = callbacks.paragrafos()[index].texto
        if (texto.none { it.isLetterOrDigit() }) return emptyList()
        val plano = callbacks.planoMultiVoz(index, voz)
        if (plano != null) return plano.map { it.text to it.voiceId }
        val vozEfetiva = callbacks.vozUnicaDePersonagem(index, voz) ?: voz
        val motorDaVoz = VoiceCatalog.effectiveEngine(vozEfetiva, motorEfetivo)
        if (usaPipelineDeOracoes(motorDaVoz)) {
            // Mesma divisão de play() (com a entonação contínua), senão o preparo gera trechos que a leitura
            // não usa.
            val oracoes = callbacks.oracoesDoParagrafo(texto, vozEfetiva)
            if (oracoes.size > 1) return oracoes.map { it.textoParaSintese to vozEfetiva }
        }
        return listOf(texto to vozEfetiva)
    }

    /** Quantas unidades o preparo de [desde]..[ate] sintetizaria (para estimar e confirmar com o usuário). */
    fun contarUnidadesParaPreparo(desde: Int, ate: Int): Int {
        val paragrafos = callbacks.paragrafos()
        if (paragrafos.isEmpty()) return 0
        val (voz, motor) = callbacks.vozEMotorAtual()
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
        return (desde.coerceAtLeast(0)..ate.coerceAtMost(paragrafos.lastIndex))
            .sumOf { unidadesDoParagrafo(it, voz, motorEfetivo).size }
    }

    /** Motor lento: o preparo só anda com a leitura parada. Só para a nota da confirmação (rb-25). */
    fun preparoEsperaALeitura(): Boolean {
        val (voz, motor) = callbacks.vozEMotorAtual()
        return PreparoDeCapitulo.motorLentoNoPreparo(VoiceCatalog.effectiveEngine(voz, motor), voz)
    }

    /** Unidades de [desde]..[ate], com o índice do parágrafo de cada uma. A voz e o motor vêm de quem chama. */
    fun unidadesDoCapitulo(
        desde: Int,
        ate: Int,
        voz: String,
        motorEfetivo: String
    ): List<Pair<Int, Pair<String, String>>> {
        val indices = (desde.coerceAtLeast(0)..ate.coerceAtMost(callbacks.paragrafos().lastIndex)).toList()
        return indices.flatMap { i -> unidadesDoParagrafo(i, voz, motorEfetivo).map { i to it } }
    }
}
