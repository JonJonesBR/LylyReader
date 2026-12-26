package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.util.VoiceOption

private const val LIMITE_EXCERTO_FALA_PADRAO = 140
private const val MIN_EXCERTO_PREFERIDO = 12

/**
 * Escolhe uma fala real representativa de [speakerId] para exibição e prévia de voz.
 * Prefere a primeira fala com pelo menos 12 caracteres (evita "Sim." quando há falas mais ricas)
 * e cai na primeira fala não vazia caso todas sejam muito curtas.
 */
fun primeiraFalaDoPersonagem(
    result: SpeakerAttributionResult,
    speakerId: String,
    limiteChars: Int = LIMITE_EXCERTO_FALA_PADRAO
): String? {
    val falas = result.paragraphs.asSequence()
        .flatMap { it.segments.asSequence() }
        .filter { it.speakerId == speakerId }
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
    val escolhida = falas.firstOrNull { it.length >= MIN_EXCERTO_PREFERIDO }
        ?: falas.firstOrNull()
        ?: return null
    val limpo = escolhida.replace(Regex("\\s+"), " ")
        .trim('"', '“', '”', '«', '»', '‘', '’')
        .trim()
    return if (limpo.length > limiteChars) {
        limpo.take((limiteChars - 1).coerceAtLeast(1)).trimEnd() + "…"
    } else {
        limpo
    }
}

/**
 * Motores TTS efetivos usados em conjunto pelo narrador e pelos personagens que possuem voz atribuída.
 * Mais de 1 motor indica que a leitura guiada ou geração de audiobook precisará alternar processos/motores.
 */
fun motoresDistintosNoElenco(
    result: SpeakerAttributionResult,
    narratorVoiceId: String,
    narratorEngine: String,
    resolverMotor: (voiceId: String, fallbackEngine: String) -> String
): Set<String> {
    val motores = linkedSetOf(resolverMotor(narratorVoiceId, narratorEngine))
    result.speakers.forEach { speaker ->
        val voz = speaker.voiceId?.takeIf { it.isNotBlank() }
        if (voz != null) {
            motores += resolverMotor(voz, narratorEngine)
        }
    }
    return motores
}

/** Verdadeiro quando o elenco mistura vozes de motores TTS diferentes (maior uso de RAM e tempo). */
fun elencoUsaMultiplosMotores(
    result: SpeakerAttributionResult,
    narratorVoiceId: String,
    narratorEngine: String,
    resolverMotor: (voiceId: String, fallbackEngine: String) -> String
): Boolean = motoresDistintosNoElenco(result, narratorVoiceId, narratorEngine, resolverMotor).size > 1

/** Sugestão pronta de voz base + perfil opcional de timbre/entonação por personagem. */
data class VozEPerfilSugerido(
    val voiceId: String,
    val voiceProfile: PerfilVozPersonagem? = null
)

/**
 * Monta sugestão automática de 1 toque para o elenco, priorizando estritamente vozes prontas
 * do MESMO motor do narrador, respeitando o gênero e criando variações sutis de timbre/entonação
 * quando a mesma voz base precisa ser reaproveitada.
 */
@Suppress("LongParameterList")
fun sugerirElencoAutomaticoComPerfis(
    speakers: List<DetectedSpeaker>,
    genders: Map<String, SpeakerGender>,
    candidates: List<VoiceOption>,
    narratorVoiceId: String?,
    narratorLanguage: String?,
    narratorEngine: String?,
    isReady: (VoiceOption) -> Boolean
): Map<String, VozEPerfilSugerido> {
    val sugestoes = SpeakerVoiceSuggester.suggest(
        speakers = speakers,
        genders = genders,
        candidates = candidates,
        narratorVoiceId = narratorVoiceId,
        narratorLanguage = narratorLanguage,
        narratorEngine = narratorEngine,
        isReady = isReady
    )
    return sugestoes.mapNotNull { s ->
        s.voice?.let { s.speaker.id to VozEPerfilSugerido(it.id, s.voiceProfile) }
    }.toMap()
}

/**
 * Compatibilidade: devolve apenas o mapa id do personagem → id da voz sugerida.
 */
@Suppress("LongParameterList")
fun sugerirElencoAutomatico(
    speakers: List<DetectedSpeaker>,
    genders: Map<String, SpeakerGender>,
    candidates: List<VoiceOption>,
    narratorVoiceId: String?,
    narratorLanguage: String?,
    narratorEngine: String?,
    isReady: (VoiceOption) -> Boolean
): Map<String, String> = sugerirElencoAutomaticoComPerfis(
    speakers = speakers,
    genders = genders,
    candidates = candidates,
    narratorVoiceId = narratorVoiceId,
    narratorLanguage = narratorLanguage,
    narratorEngine = narratorEngine,
    isReady = isReady
).mapValues { it.value.voiceId }
