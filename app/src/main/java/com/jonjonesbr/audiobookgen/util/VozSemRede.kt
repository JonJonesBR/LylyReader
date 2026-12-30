package com.jonjonesbr.audiobookgen.util

import java.util.Locale

/**
 * Voz do celular que lê sem internet. Ignora as que precisam baixar no sistema ou de rede. Procura nos [idiomas] na
 * ordem dada (idioma do livro, depois o do app) e nunca cai para outro idioma: sem voz de nenhum deles, devolve null.
 * Dentro do idioma, a voz genérica de motor de terceiros fica por último (não se sabe se ela usa a rede); depois
 * vale a mesma região e a maior qualidade.
 */
fun vozSemRede(vozes: List<VoiceOption>, idiomas: List<String>): VoiceOption? {
    val prontas = vozes.filter { !it.precisaBaixarNoSistema && !it.precisaInternet }
    for (idioma in idiomas) {
        val alvo = Locale.forLanguageTag(idioma)
        if (alvo.language.isEmpty()) continue
        val doIdioma = prontas.filter { Locale.forLanguageTag(it.language).language == alvo.language }
        if (doIdioma.isNotEmpty()) return doIdioma.maxWithOrNull(porRegiaoEQualidade(alvo.country))
    }
    return null
}

private fun porRegiaoEQualidade(regiao: String): Comparator<VoiceOption> =
    compareBy<VoiceOption> { !it.isGenerico }
        .thenBy { regiao.isNotEmpty() && Locale.forLanguageTag(it.language).country == regiao }
        .thenBy { it.qualidade }
