package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.MargensV3
import com.jonjonesbr.audiobookgen.domain.NarracaoV3
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes
import com.jonjonesbr.audiobookgen.util.OracaoGuia
import kotlin.math.abs

/** Só para o texto falado. O destaque e o progresso usam sempre as palavras originais. */
internal object PortuguesV3 {
    private val palavras = Regex("[\\p{L}\\p{M}\\p{N}_]+")
    private val pronuncias = mapOf(
        "gente" to "gênti", "noite" to "nôiti", "frente" to "frênti",
        "tarde" to "tárdi", "cidade" to "cidádi", "ponte" to "pônti"
    )

    fun pronunciar(texto: String): String = palavras.replace(texto) { resultado ->
        val original = resultado.value
        val fala = pronuncias[original.lowercase()]
        when {
            fala == null -> original
            original.all { it.isUpperCase() } -> fala.uppercase()
            original.first().isUpperCase() -> fala.replaceFirstChar { it.uppercaseChar() }
            else -> fala
        }
    }

    fun dividir(texto: String, perfil: NarracaoV3): List<OracaoGuia> {
        val limite = perfil.contexto
        val frases = DivisorDeOracoes.dividirEmOracoes(texto)
        val grupos = DivisorDeOracoes.agruparOracoesCurta(frases, limite, limite)
        val partes = DivisorDeOracoes.partirLongas(grupos, limite, contextual = true)
        val margem = perfil.pausaMs / 2
        fun emenda(i: Int) = partes.getOrNull(i + 1)?.continuacao == true &&
            !TrechosSupertonic.terminaComPausa(partes[i].texto)
        return TrechosSupertonic.marcarContinuacoes(partes).mapIndexed { i, parte ->
            val inicio = if (i > 0 && emenda(i - 1)) margem else null
            val fim = if (emenda(i)) perfil.pausaMs - margem else null
            if (inicio == null && fim == null) parte else parte.copy(margens = MargensV3(inicio, fim))
        }
    }

    // PCM16, ganho unitário. Só descarta janelas inteiras de 10 ms abaixo de 0,001 de amplitude.
    private const val LIMIAR = 32
    private const val JANELAS_POR_SEGUNDO = 100
    private const val MS_POR_SEGUNDO = 1_000

    fun recorte(pcm: ShortArray, taxa: Int, margens: MargensV3): IntRange {
        val janela = (taxa / JANELAS_POR_SEGUNDO).coerceAtLeast(1)
        fun remover(silencio: Int, ms: Int?) =
            if (ms == null) 0 else (silencio / janela * janela - taxa * ms / MS_POR_SEGUNDO).coerceAtLeast(0)
        val primeiro = pcm.indexOfFirst { abs(it.toInt()) > LIMIAR }
        if (primeiro < 0) return pcm.indices
        val ultimo = pcm.indexOfLast { abs(it.toInt()) > LIMIAR }
        val inicio = remover(primeiro, margens.inicioMs)
        val fim = pcm.size - remover(pcm.lastIndex - ultimo, margens.fimMs)
        return inicio until fim
    }
}
