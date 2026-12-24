package com.jonjonesbr.audiobookgen.domain

/**
 * Regras puras da migração da limpeza para os dados que apontam para parágrafos (personagens, falas corrigidas, IA).
 * Os índices antigos viram índices novos pelo [mapa] devolvido pelo Python (migracao_limpeza.py).
 */

/** Índice do parágrafo novo para um índice antigo; fora da faixa, vale o mais próximo. Sem mapa, null. */
fun indiceNovoDoParagrafo(indiceAntigo: Int, mapa: List<Int>): Int? =
    if (mapa.isEmpty()) null else mapa[indiceAntigo.coerceIn(0, mapa.lastIndex)]

/** Quantas falas o parágrafo tem, contadas do mesmo jeito que a análise local conta. */
fun quantidadeDeFalas(paragrafo: String): Int = OfflineSpeakerAttributor.partsOf(paragrafo).count { it.speech }

/**
 * Falas corrigidas à mão ou pela IA, (parágrafo antigo, nº da fala) → nome, levadas para o parágrafo novo. Só migra
 * com correspondência exata do parágrafo e com o mesmo número de falas; senão a correção some e a análise volta a
 * valer para ela.
 */
fun remapearFalas(
    falas: Map<Pair<Int, Int>, String>,
    antigos: List<String>,
    novos: List<String>,
    mapa: List<Int>,
    exatos: List<Boolean>,
): Map<Pair<Int, Int>, String> {
    val resultado = mutableMapOf<Pair<Int, Int>, String>()
    falas.forEach { (chave, nome) ->
        val destino = destinoQueConservaFalas(chave.first, antigos, novos, mapa, exatos) ?: return@forEach
        resultado[destino to chave.second] = nome
    }
    return resultado
}

/** Parágrafos já analisados pela IA: vale a mesma regra das falas (correspondência exata e mesmo número de falas). */
fun remapearParagrafos(
    paragrafos: Set<Int>,
    antigos: List<String>,
    novos: List<String>,
    mapa: List<Int>,
    exatos: List<Boolean>,
): Set<Int> = paragrafos.mapNotNull { destinoQueConservaFalas(it, antigos, novos, mapa, exatos) }.toSet()

/** Correções do usuário: os apelidos (nome → nome) não dependem de índice, então seguem como estão. */
fun migrarEdicoesDeFalas(
    edicoes: SpeakerEdits,
    antigos: List<String>,
    novos: List<String>,
    mapa: List<Int>,
    exatos: List<Boolean>,
): SpeakerEdits = edicoes.copy(lines = remapearFalas(edicoes.lines, antigos, novos, mapa, exatos))

/** Estado da análise por IA: as falas e os parágrafos concluídos seguem a mesma regra de [remapearFalas]. */
fun migrarEstadoDaIa(
    estado: SpeakerAiStore.State,
    antigos: List<String>,
    novos: List<String>,
    mapa: List<Int>,
    exatos: List<Boolean>,
): SpeakerAiStore.State = SpeakerAiStore.State(
    labels = remapearFalas(estado.labels, antigos, novos, mapa, exatos),
    doneParagraphs = remapearParagrafos(estado.doneParagraphs, antigos, novos, mapa, exatos),
)

/**
 * Posição de leitura no texto novo. Com o mapa do Python, a posição passa pelo texto antigo (reescalada se o total
 * salvo for de outra divisão). Sem mapa (o Python falhou), vale a regra proporcional que já existia.
 */
fun posicaoMigrada(posicao: Int, mapa: List<Int>?, totalSalvo: Int, totalAntigo: Int, totalNovo: Int): Int = when {
    posicao < 0 -> posicao
    mapa.isNullOrEmpty() -> reescalarPosicaoLeitura(posicao, totalSalvo, totalNovo)
    else -> mapa[reescalarPosicaoLeitura(posicao, totalSalvo, totalAntigo).coerceIn(0, mapa.lastIndex)]
}

/** Trecho do parágrafo entre [inicio] e [fim] (exclusivo), limitado ao texto; vazio se não há nada para recortar. */
fun recortarTrecho(texto: String, inicio: Int, fim: Int): String {
    val ini = inicio.coerceIn(0, texto.length)
    val end = fim.coerceIn(ini, texto.length)
    return texto.substring(ini, end)
}

/**
 * Índice novo do parágrafo, se o mesmo parágrafo bruto existe no novo ([exatos]) e ele tem o mesmo número de falas
 * nos dois textos. Parágrafo sem correspondência exata não migra: o mapa aproximado não basta para uma fala.
 */
private fun destinoQueConservaFalas(
    indiceAntigo: Int,
    antigos: List<String>,
    novos: List<String>,
    mapa: List<Int>,
    exatos: List<Boolean>,
): Int? {
    if (exatos.getOrNull(indiceAntigo) != true) return null
    val textoAntigo = antigos.getOrNull(indiceAntigo)
    val destino = indiceNovoDoParagrafo(indiceAntigo, mapa)
    val textoNovo = destino?.let { novos.getOrNull(it) }
    val mesmasFalas = textoAntigo != null && textoNovo != null &&
        quantidadeDeFalas(textoAntigo) == quantidadeDeFalas(textoNovo)
    return destino.takeIf { mesmasFalas }
}
