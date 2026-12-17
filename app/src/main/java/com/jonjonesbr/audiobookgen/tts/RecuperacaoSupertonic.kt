package com.jonjonesbr.audiobookgen.tts

internal data class FalaVerificada(
    val audio: ByteArray,
    val velocidade: Float,
    val tentativas: Int = 0,
    val rapido: Boolean = false,
    val dividido: Boolean = false
)

/** Mantém até duas correções de velocidade e uma divisão, sem repetir as metades. */
internal class RecuperacaoSupertonic(
    private val taxa: Int,
    private val pausaAmostras: Int,
    private val tipico: Float?,
    private val anteciparDivisao: Boolean,
    private val sintetizar: (String, Float) -> ByteArray?
) {
    fun verificar(texto: String, inicial: ByteArray, velocidade: Float): FalaVerificada {
        val original = FalaVerificada(inicial, velocidade)
        val ajuste = corrigir(texto, original) ?: return original
        val primeira = repetir(texto, original, ajuste)
        return primeira?.let { verificarPrimeiraCorrecao(texto, it) } ?: ultimoRecurso(texto, original)
    }

    private fun verificarPrimeiraCorrecao(texto: String, primeira: FalaVerificada): FalaVerificada {
        val segundoAjuste = corrigir(texto, primeira)
        return if (segundoAjuste == null) primeira else tentarSegundaCorrecao(texto, primeira, segundoAjuste)
    }

    // Se a primeira correção também falhou, a V3 tenta as metades na velocidade da segunda.
    // Só poupa a segunda frase inteira se AMBAS passarem, sem contar a pausa como fala.
    private fun tentarSegundaCorrecao(texto: String, primeira: FalaVerificada, ajuste: Float): FalaVerificada {
        val partes = if (anteciparDivisao) dividir(texto, ajuste) else null
        val antecipada = partes?.juntarSeValidas(primeira.audio.size)
        if (antecipada != null) return FalaVerificada(antecipada, ajuste, primeira.tentativas, dividido = true)
        val segunda = repetir(texto, primeira, ajuste)
        return when {
            segunda == null -> ultimoRecurso(texto, primeira)
            corrigir(texto, segunda) == null -> segunda
            anteciparDivisao -> aproveitar(segunda, partes)
            else -> ultimoRecurso(texto, segunda)
        }
    }

    private fun corrigir(texto: String, fala: FalaVerificada) =
        TrechosSupertonic.velocidadeParaRefazer(texto, fala.audio.segundosPcm16(taxa), fala.velocidade, tipico)

    private fun repetir(texto: String, anterior: FalaVerificada, ajuste: Float): FalaVerificada? =
        sintetizar(texto, ajuste)?.takeIf { it.isNotEmpty() }?.let {
            FalaVerificada(it, ajuste, anterior.tentativas + 1)
        }

    private fun ultimoRecurso(texto: String, fala: FalaVerificada) =
        aproveitar(fala, dividir(texto, fala.velocidade))

    private fun aproveitar(fala: FalaVerificada, partes: Metades?): FalaVerificada {
        val maior = partes?.juntar(fala.audio.size)
        return fala.copy(audio = maior ?: fala.audio, rapido = true, dividido = maior != null)
    }

    private inner class Metades(val audios: List<ByteArray>, val validas: Boolean) {
        fun juntar(tamanho: Int) = TrechosSupertonic.emendarSeMaior(audios, pausaAmostras, tamanho)
        fun juntarSeValidas(tamanho: Int) = if (validas && audios.sumOf { it.size } > tamanho) juntar(tamanho) else null
    }

    private fun dividir(texto: String, velocidade: Float): Metades? {
        val metades = TrechosSupertonic.metades(texto) ?: return null
        val audios = metades.mapNotNull { parte -> sintetizar(parte, velocidade)?.takeIf { it.isNotEmpty() } }
        return if (audios.size == metades.size) Metades(audios, validar(metades, audios, velocidade)) else null
    }

    private fun validar(metades: List<String>, audios: List<ByteArray>, velocidade: Float): Boolean =
        metades.indices.all { i ->
            val segundos = audios[i].segundosPcm16(taxa)
            TrechosSupertonic.ritmo(metades[i], segundos, velocidade) != null &&
                TrechosSupertonic.velocidadeParaRefazer(metades[i], segundos, velocidade, tipico) == null
        }
}
