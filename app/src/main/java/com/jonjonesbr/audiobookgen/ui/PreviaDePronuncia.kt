package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.EscopoPronuncia
import com.jonjonesbr.audiobookgen.domain.PronunciationDictionary
import com.jonjonesbr.audiobookgen.domain.PronunciationEntry
import com.jonjonesbr.audiobookgen.util.DivisorDeOracoes

private const val LIMITE_PREVIA_PRONUNCIA = 300

/** Simula salvar ou remover a regra no escopo escolhido, inclusive a precedência do livro sobre o global. */
internal fun previaDaRevisao(
    frase: String,
    entrada: PronunciationEntry,
    escopo: EscopoPronuncia,
    global: PronunciationDictionary,
    livro: PronunciationDictionary
): String {
    fun editar(base: PronunciationDictionary) =
        if (entrada.spoken.isBlank()) base.without(entrada.word) else base.with(entrada)
    val efetivo = when (escopo) {
        EscopoPronuncia.LIVRO -> PronunciationDictionary.mesclar(global, editar(livro))
        EscopoPronuncia.TODOS -> PronunciationDictionary.mesclar(editar(global), livro)
    }
    return efetivo.apply(frase)
}

/** A seleção usa a ocorrência marcada. Na lista de palavras do parágrafo vale a primeira ocorrência. */
internal fun fraseDaPronuncia(paragrafo: String, palavra: String, inicio: Int? = null): String? {
    if (palavra.isBlank() || palavra.length > LIMITE_PREVIA_PRONUNCIA) return null
    val busca = PronunciationDictionary.EMPTY.with(PronunciationEntry(palavra, palavra))
    val posicao = inicio?.let { paragrafo.indexOf(palavra, it) }
    val oracao = DivisorDeOracoes.dividirEmOracoes(paragrafo).firstOrNull {
        if (posicao == null) busca.contemCorrespondencia(it.texto)
        else posicao >= it.charsAcumulados && posicao + palavra.length <= it.charsAcumulados + it.texto.length
    }
    return DivisorDeOracoes.partirLongas(listOfNotNull(oracao), LIMITE_PREVIA_PRONUNCIA).firstOrNull {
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
