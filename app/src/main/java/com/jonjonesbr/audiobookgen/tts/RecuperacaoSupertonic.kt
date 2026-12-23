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
    private val v3: Boolean,
    private val tipicoLiquido: Float? = null,
    private val sintetizar: (String, Float) -> ByteArray?
) {
    fun verificar(texto: String, inicial: ByteArray, velocidade: Float): FalaVerificada {
        val original = FalaVerificada(inicial, velocidade)
        val ajuste = corrigir(texto, original) ?: return original
        val primeira = repetir(texto, original, ajuste)
        return primeira?.let { verificarPrimeiraCorrecao(texto, it, velocidade) }
            ?: ultimoRecurso(texto, original, velocidade)
    }

    private fun verificarPrimeiraCorrecao(texto: String, primeira: FalaVerificada, pedida: Float): FalaVerificada {
        val ajuste = corrigir(texto, primeira, pedida) ?: return primeira
        return tentarSegundaCorrecao(texto, primeira, ajuste, pedida)
    }

    // Cada metade tem uma previsão de duração própria. A V3 começa de novo no ritmo pedido
    // para não aplicar a desaceleração da frase inteira a duas partes que já sairiam naturais.
    private fun tentarSegundaCorrecao(
        texto: String,
        primeira: FalaVerificada,
        ajuste: Float,
        pedida: Float
    ): FalaVerificada {
        // Sem pontuação, dê à frase inteira a chance de manter a prosódia.
        val corte = if (v3) TrechosSupertonic.metades(texto) else null
        val antecipar = corte != null && TrechosSupertonic.terminaComPausa(corte.first())
        val partes = if (antecipar) dividir(corte, pedida) else null
        val antecipada = partes?.juntarSeValidas(primeira.audio.size)
        if (antecipada != null) return FalaVerificada(antecipada, pedida, primeira.tentativas, dividido = true)
        val segunda = repetir(texto, primeira, ajuste)
        return when {
            segunda != null && corrigir(texto, segunda, pedida) == null -> segunda
            antecipar -> aproveitar(segunda ?: primeira, partes, pedida)
            else -> ultimoRecurso(texto, segunda ?: primeira, pedida)
        }
    }

    private fun corrigir(texto: String, fala: FalaVerificada, pedida: Float = fala.velocidade): Float? {
        val medida = if (v3) pedida else fala.velocidade
        val ajuste = TrechosSupertonic.velocidadeParaRefazer(
            texto, fala.audio.segundosPcm16(taxa), fala.velocidade, tipico, medida
        ) ?: return null
        return if (falaNormal(texto, fala.audio, medida)) null else ajuste
    }

    /** Só é consultada quando o ritmo bruto já pediu refazer: a fala sem as bordas está no ritmo habitual? */
    private fun falaNormal(texto: String, audio: ByteArray, velocidade: Float): Boolean =
        TrechosSupertonic.ritmoSoDaFalaNormal(
            texto, audio.segundosPcm16(taxa), audio.segundosDeFalaPcm16(taxa), velocidade, tipicoLiquido
        )

    private fun repetir(texto: String, anterior: FalaVerificada, ajuste: Float): FalaVerificada? =
        sintetizar(texto, ajuste)?.takeIf { it.isNotEmpty() }?.let {
            FalaVerificada(it, ajuste, anterior.tentativas + 1)
        }

    private fun ultimoRecurso(texto: String, fala: FalaVerificada, pedida: Float): FalaVerificada {
        val velocidade = if (v3) pedida else fala.velocidade
        return aproveitar(fala, dividir(TrechosSupertonic.metades(texto), velocidade), velocidade)
    }

    private fun aproveitar(fala: FalaVerificada, partes: Metades?, velocidade: Float): FalaVerificada {
        val maior = partes?.juntar(fala.audio.size) ?: return fala.copy(rapido = true)
        return fala.copy(audio = maior, velocidade = velocidade, rapido = true, dividido = true)
    }

    private inner class Metades(val audios: List<ByteArray>, val validas: Boolean, val pausa: Int) {
        fun juntar(tamanho: Int) = TrechosSupertonic.emendarSeMaior(audios, pausa, tamanho)
        fun juntarSeValidas(tamanho: Int) = if (validas && audios.sumOf { it.size } > tamanho) juntar(tamanho) else null
    }

    private fun dividir(metades: List<String>?, velocidade: Float): Metades? {
        if (metades == null) return null
        val continua = v3 && !TrechosSupertonic.terminaComPausa(metades.first())
        val audios = metades.mapIndexedNotNull { i, parte ->
            val entrada = if (continua && i == 0) TrechosSupertonic.paraContinuar(parte) else parte
            sintetizar(entrada, velocidade)?.takeIf { it.isNotEmpty() }
        }
        return if (audios.size == metades.size) {
            Metades(audios, validar(metades, audios, velocidade), if (continua) 0 else pausaAmostras)
        } else {
            null
        }
    }

    private fun validar(metades: List<String>, audios: List<ByteArray>, velocidade: Float): Boolean =
        metades.indices.all { i ->
            val segundos = audios[i].segundosPcm16(taxa)
            TrechosSupertonic.ritmo(metades[i], segundos, velocidade) != null &&
                (TrechosSupertonic.velocidadeParaRefazer(metades[i], segundos, velocidade, tipico) == null ||
                    falaNormal(metades[i], audios[i], velocidade))
        }
}
