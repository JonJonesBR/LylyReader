package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.PronunciationDictionary
import com.jonjonesbr.audiobookgen.domain.PronunciationEntry
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes

private const val LIMITE_PREVIA_PRONUNCIA = 300

/** A seleção usa a ocorrência marcada. Na lista de palavras do parágrafo vale a primeira ocorrência. */
internal fun fraseDaPronuncia(paragrafo: String, palavra: String, inicio: Int? = null): String? {
    if (palavra.isBlank() || palavra.length > LIMITE_PREVIA_PRONUNCIA) return null
    val busca = PronunciationDictionary.EMPTY.with(PronunciationEntry(palavra, palavra))
    val posicao = inicio?.let { paragrafo.indexOf(palavra, it) }
    val oracao = DivisorDeOracoes.dividirEmOracoes(paragrafo).firstOrNull {
        if (posicao == null) busca.contemCorrespondencia(it.texto)
        else posicao >= it.charsAcumulados && posicao + palavra.length <= it.charsAcumulados + it.texto.length
    } ?: return null
    return DivisorDeOracoes.partirLongas(listOf(oracao), LIMITE_PREVIA_PRONUNCIA).firstOrNull {
        val proximo = posicao == null || posicao in it.charsAcumulados until it.charsAcumulados + it.texto.length
        proximo && it.texto.length <= LIMITE_PREVIA_PRONUNCIA && it.texto != palavra &&
            busca.contemCorrespondencia(it.texto)
    }?.texto
}

/** O rascunho só vale para esta síntese. Não modifica o dicionário nem reaplica regras à grafia falada. */
internal fun previaNaFrase(
    frase: String,
    palavra: String,
    falada: String,
    dicionario: PronunciationDictionary,
): String? {
    val entrada = PronunciationEntry(palavra, falada.trim().ifEmpty { palavra })
    if (!PronunciationDictionary.EMPTY.with(entrada).contemCorrespondencia(frase)) return null
    return dicionario.with(entrada).apply(frase)
}
