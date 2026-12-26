package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.removerMarcadoresDeNotaParaFala

/**
 * Remove marcadores numéricos de nota de rodapé (`[1]`, `¹`) apenas do texto enviado à síntese
 * quando a preferência do usuário está ligada, mantendo o texto exibido na tela inalterado.
 */
class SinteseSemNotasRodape(
    private val inner: TtsSynthesizer,
    private val pularNotas: () -> Boolean
) : TtsSynthesizer {

    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        val textoParaFala = if (pularNotas()) {
            removerMarcadoresDeNotaParaFala(texto).ifBlank { texto }
        } else {
            texto
        }
        return inner.synthesize(textoParaFala, voz, ritmo)
    }

    override fun ultimoErro(): String? = inner.ultimoErro()
}
