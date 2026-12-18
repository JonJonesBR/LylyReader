package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.domain.PronunciationDictionary
import com.jonjonesbr.audiobookgen.util.OracaoGuia

/**
 * Aplica o dicionário de pronúncia do usuário ao texto antes de qualquer motor sintetizar.
 * A chave do cache de áudio usa o texto já trocado, então mudar o dicionário refaz só o que mudou.
 */
class PronunciationSynthesizer(
    private val inner: TtsSynthesizer,
    private val dicionario: () -> PronunciationDictionary
) : TtsSynthesizer {
    override suspend fun synthesize(texto: String, voz: String, ritmo: Int): String? {
        VocabularioDoLivro.aguardar() // o normalizador do motor consulta o vocabulário do livro
        return inner.synthesize(dicionario().apply(texto), voz, ritmo)
    }

    override suspend fun sintetizarOracao(oracao: OracaoGuia, voz: String, ritmo: Int): String? {
        VocabularioDoLivro.aguardar()
        val fala = dicionario().apply(oracao.textoParaSintese)
        return inner.sintetizarOracao(oracao.copy(textoParaSintese = fala), voz, ritmo)
    }

    override fun ultimoErro(): String? = inner.ultimoErro()
}
