package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.util.LanguageDetector

/**
 * Vozes multilíngues do Supertonic V2 (sem sufixo `-pt`) que podem usar o pacote V1 quando o
 * texto é inglês. As demais (`-pt`, F2–F5, M2–M5 e todas as `supertonic-v3-*`) não usam V1.
 */
private val VOZES_MULTILINGUES_COM_V1 = setOf("supertonic-f1", "supertonic-m1")

fun ehVozSupertonicV3(voiceId: String): Boolean = voiceId.startsWith("supertonic-v3-")

/**
 * Pacote do Supertonic que sintetiza [voiceId] para [texto]: "v1", "v2" ou "v3". Função pura e
 * determinística — o cache e o motor devem usar esta mesma regra.
 *
 * "v3" para qualquer voz `supertonic-v3-*`. "v1" só para as vozes multilíngues f1/m1 quando o
 * texto é detectado como inglês. Sem evidência de inglês (texto vazio ou sem palavras conhecidas),
 * ou para qualquer outra voz, é "v2".
 */
fun versaoSupertonic(voiceId: String, texto: String): String = when {
    ehVozSupertonicV3(voiceId) -> "v3"
    voiceId !in VOZES_MULTILINGUES_COM_V1 -> "v2"
    LanguageDetector.detectLanguageOrNull(texto) == "en-US" -> "v1"
    else -> "v2"
}

/**
 * Versão que o motor e o cache usam de fato: a desejada por [versaoSupertonic], com fallback para
 * "v2" quando a desejada é "v1" mas o pacote V1 não está instalado ([v1Pronto] false). Ponto único
 * da regra: cache e motor chamam esta função com o mesmo (voiceId, texto).
 */
fun versaoEfetivaSupertonic(voiceId: String, texto: String, v1Pronto: Boolean): String {
    val desejada = versaoSupertonic(voiceId, texto)
    return if (desejada == "v1" && !v1Pronto) "v2" else desejada
}

/**
 * Código de idioma passado ao nativo ("en", "pt", "es", ou "na" no V3) para a [versao] escolhida.
 * O V1 é só inglês: recebe sempre "en" (lang pt/es no V1 faria o modelo soletrar o texto).
 * No V2/V3, vozes "-pt" forçam "pt"; as multilíngues seguem a detecção do texto, e no V3 idiomas
 * fora de pt/es/en usam o modo agnóstico ("na") suportado pelo modelo de 31 idiomas.
 */
fun idiomaNativoSupertonic(voiceId: String, texto: String, versao: String): String = when {
    versao == "v1" -> "en"
    voiceId.endsWith("-pt", ignoreCase = true) -> "pt"
    versao == "v3" -> idiomaNativoV3(texto)
    else -> when (LanguageDetector.detectLanguage(texto)) {
        "pt-BR" -> "pt"
        "es-ES" -> "es"
        else -> "en"
    }
}

private fun idiomaNativoV3(texto: String): String = when (LanguageDetector.detectLanguageOrNull(texto)) {
    "pt-BR" -> "pt"
    "es-ES" -> "es"
    "en-US" -> "en"
    else -> "na"
}
