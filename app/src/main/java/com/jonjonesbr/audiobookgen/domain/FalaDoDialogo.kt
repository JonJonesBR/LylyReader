package com.jonjonesbr.audiobookgen.domain

internal data class FalaDoDialogo(val personagem: String?, val segmento: VoiceAssignedSegment)

private const val MAX_FALAS = 3

/**
 * Prefere o primeiro diálogo com três vozes, depois a primeira troca de voz. Só usa falas
 * inteiras e vizinhas do livro, sem juntar cenas nem gastar mais que uma prévia de abertura.
 */
internal fun dialogoDoElenco(resultado: SpeakerAttributionResult, narrador: String): List<FalaDoDialogo> {
    val personagens = resultado.speakers.associateBy { it.id }
    val janela = ArrayDeque<FalaDoDialogo>()
    var primeiraTroca = emptyList<FalaDoDialogo>()
    var anterior = -1
    for (paragrafo in resultado.paragraphs) {
        if (paragrafo.paragraphIndex != anterior + 1) janela.clear()
        anterior = paragrafo.paragraphIndex
        for (parte in paragrafo.segments) {
            if (!parte.cabeNaPrevia()) {
                janela.clear()
                continue
            }
            val personagem = personagens[parte.speakerId]
            val fala = FalaDoDialogo(personagem?.name, parte.comVoz(personagem, narrador))
            if (janela.lastOrNull()?.mesmaVoz(fala) == true) janela.clear()
            janela.addLast(fala)
            while (janela.size > MAX_FALAS || janela.sumOf { it.segmento.text.length } > LIMITE_DA_PREVIA) {
                janela.removeFirst()
            }
            if (janela.size == MAX_FALAS && !janela.first().mesmaVoz(fala)) return janela.toList()
            if (janela.size == 2 && primeiraTroca.isEmpty()) primeiraTroca = janela.toList()
        }
    }
    return primeiraTroca
}

private fun SpeakerSegment.cabeNaPrevia(): Boolean =
    text.length <= LIMITE_DA_PREVIA && text.any(Char::isLetterOrDigit)

private fun FalaDoDialogo.mesmaVoz(outra: FalaDoDialogo): Boolean =
    segmento.voiceId == outra.segmento.voiceId && segmento.voiceProfile == outra.segmento.voiceProfile
