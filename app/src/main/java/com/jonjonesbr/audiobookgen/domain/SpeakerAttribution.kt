package com.jonjonesbr.audiobookgen.domain

import java.text.Normalizer

data class SpeakerSegment(val speakerId: String, val text: String)

data class DetectedSpeaker(
    val id: String,
    val name: String,
    val utteranceCount: Int,
    val voiceId: String? = null,
    val voiceProfile: PerfilVozPersonagem? = null
)

data class ParagraphSpeakerSegments(
    val paragraphIndex: Int,
    val segments: List<SpeakerSegment>,
    val sourceText: String? = null
)

data class VoiceAssignedSegment(
    val text: String,
    val voiceId: String,
    val voiceProfile: PerfilVozPersonagem? = null
)

/** Confiança da atribuição offline de uma fala (orienta revisão e modo híbrido de IA). */
enum class SpeechConfidence { HIGH, AMBIGUOUS }

data class SpeakerAttributionResult(
    val speakers: List<DetectedSpeaker>,
    val paragraphs: List<ParagraphSpeakerSegments>
) {
    /** Resolve cada segmento para uma voz; ausências sempre usam a voz do narrador. */
    fun voicePlan(paragraphIndex: Int, narratorVoiceId: String): List<VoiceAssignedSegment> {
        val paragraph = paragraphs.firstOrNull { it.paragraphIndex == paragraphIndex } ?: return emptyList()
        val speakersById = speakers.associateBy { it.id }
        return paragraph.segments.map { segment ->
            segment.comVoz(speakersById[segment.speakerId], narratorVoiceId)
        }
    }
}

internal fun SpeakerSegment.comVoz(speaker: DetectedSpeaker?, narratorVoiceId: String) =
    VoiceAssignedSegment(
        text = text,
        voiceId = speaker?.voiceId?.takeIf(String::isNotBlank) ?: narratorVoiceId,
        voiceProfile = speaker?.voiceProfile?.takeIf { it.ativo }
    )

/**
 * Atribuição local de falas. Fase 1 reconhece quem fala por nome, papel ("o velho") ou pronome
 * (português, inglês e espanhol). Fase 2 resolve as falas sem nome pelo contexto: pronome ↔ gênero
 * do último personagem, continuação no mesmo parágrafo, alternância em diálogo e sujeito da frase
 * de narração vizinha. Só personagens com nome explícito no livro entram no elenco (máx. 6); o que
 * continua ambíguo fica com o narrador.
 */
object OfflineSpeakerAttributor {
    const val NARRATOR_ID = "narrator"
    const val MAX_CHARACTER_SPEAKERS = 40

    /** Subir quando o algoritmo mudar: os mapas em cache de versões anteriores são reanalisados. */
    const val ANALYSIS_VERSION = 6

    /** Parágrafos sem fala depois dos quais a memória de cena (pronomes/personagens ativos) zera. */
    private const val SCENE_MAX_GAP = 10

    /** Para alternância e vocativo, a última fala resolvida pode estar a até este nº de parágrafos. */
    private const val ALTERNATION_MAX_GAP = 2

    private const val TITLE_ABBREVIATION = "(?:(?i:sra?|srta|dra?|profa?|mrs?|ms)|D)\\."

    /**
     * Título abreviado antes do nome, com o artigo que o acompanha ("o Sr. Darcy", "a Dra. Lima", "Mr. Bingley").
     * Só em palavra inteira: em "na pedra. Maria disse" não há "dra.".
     */
    private const val TITLE =
        "(?:(?<![\\p{L}\\p{N}])(?:(?i:o|a|the|el|la)\\s+)?$TITLE_ABBREVIATION\\s+)?"
    private const val NAME_TOKEN = "[\\p{Lu}](?:[\\p{L}’'\\-]+|\\.)"
    private const val NAME = "$TITLE$NAME_TOKEN(?:\\s+$NAME_TOKEN){0,2}"
    private const val VERBS_PT =
        "disse|diz|dizia|perguntou|pergunta|perguntava|respondeu|responde|respondia|falou|fala|falava|" +
            "gritou|grita|gritava|sussurrou|sussurra|sussurrava|murmurou|murmura|murmurava|comentou|comenta|" +
            "retrucou|retruca|chamou|chama|chamava|resmungou|resmunga|resmungava|pediu|pede|pedia|" +
            "ordenou|ordena|ordenava|exclamou|exclama|exclamava|questionou|questiona|acrescentou|acrescenta|" +
            "continuou|continua|continuava|insistiu|insiste|insistia|declarou|declara|explicou|explica|explicava|" +
            "concluiu|conclui|replicou|replica|balbuciou|gemeu|berrou|berrava|bradou|rugiu|cochichou|" +
            "sugeriu|sugere|ponderou|observou|observa|lembrou|lembra|avisou|alertou|gaguejou|interrompeu|" +
            "completou|emendou|retorquiu|afirmou|afirma|negou|confessou|admitiu|rebateu|indagou|inquiriu|" +
            "suspirou|suspira|riu|sorriu|anunciou|prosseguiu|sentenciou|confirmou|provocou|agradeceu|" +
            "reclamou|protestou|concordou|repetiu|repetia|começou|fez|advertiu|prometeu|atalhou|gracejou|" +
            "brincou|brincava|rosnou|grunhiu|cumprimentou|cortou|corrigiu|apontou|bufou|esbravejou|ofegou|" +
            "chiou|zombou|ironizou|disparou|retomou|arrematou|devolveu|soltou|decretou|finalizou|argumentou|" +
            "objetou|implorou|suplicou|esclareceu|informou|relatou|vociferou|uivou|sibilou|choramingou|chorou|" +
            "soluçou|repreendeu|encorajou|convidou|desafiou|ameaçou|anuiu|assentiu|cantou|cantava|cantarolou|" +
            "pigarreou|tossiu|arfou"
    private const val VERBS_EN =
        "said|says|asked|asks|replied|replies|answered|answers|whispered|whispers|shouted|shouts|cried|" +
            "muttered|murmured|exclaimed|added|adds|continued|explained|demanded|called|yelled|snapped|" +
            "sighed|laughed|remarked|declared|suggested|insisted|responded|inquired|announced|growled|" +
            "stammered|gasped|interrupted|protested|agreed|sang|hummed"
    private const val VERBS_ES =
        "dijo|dice|decía|preguntó|pregunta|respondió|susurró|gritó|murmuró|exclamó|añadió|contestó|" +
            "replicó|comentó|explicó|insistió|declaró|sugirió|ordenó|suspiró|balbuceó|interrumpió|" +
            "continuó|afirmó|cantó|cantaba"
    private const val ENCLITIC = "(?:-(?:lhe|lhes|me|te|nos|o|a))?"
    private const val VERB = "(?:$VERBS_PT|$VERBS_EN|$VERBS_ES)$ENCLITIC"
    private const val VERBS_1P =
        "falei|respondi|perguntei|comentei|retruquei|murmurei|sussurrei|gritei|exclamei|observei|" +
            "insisti|expliquei|concluí|acrescentei|continuei|sugeri|pedi|ordenei|admiti|confessei|" +
            "rebati|suspirei|declarei|afirmei|avisei|lembrei|alertei|interrompi|completei|emendei|" +
            "indaguei|questionei|prossegui|anunciei|fiz|comecei|repeti|concordei|protestei|agradeci|" +
            "reclamei|provoquei"
    private const val PRONOUN = "(?:ele|ela|he|she|él|ella)"
    private const val ROLE =
        "(?:velho|velha|homem|mulher|moça|moço|rapaz|garoto|garota|menino|menina|professor|professora|" +
            "capitão|rei|rainha|doutor|doutora|padre|soldado|guarda|médico|médica|jovem|estranho|estranha|" +
            "barman|garçom|garçonete|computador|robô|voz|baleia|vogon|policial|juiz|juíza|prefeito|prefeita|" +
            "piloto|marinheiro|presidente|ministro|ministra|chefe|gerente|motorista|enfermeira|enfermeiro|" +
            "mestre|mestra|sacerdote|monge|cavaleiro|príncipe|princesa|criança|ancião|anciã|mordomo|" +
            "empregada|porteiro|recepcionista|secretária|secretário|advogado|advogada|detetive|inspetor|" +
            "inspetora|tenente|sargento|coronel|general|almirante|xerife|man|woman|boy|girl|stranger|" +
            "bartender|computer|robot|voice|guard|officer|captain|doctor|camarero|camarera|guardia|" +
            "anciano|anciana|computadora)"

    private val quotedSpeech = Regex("“[^”]+”|«[^»]+»|\"[^\"]+\"")
    /** Travessão, meias-riscas e barra horizontal usados como marcador de diálogo (cada livro usa um). */
    private const val DASHES = "\\u2012\\u2013\\u2014\\u2015\\u2212"
    /** Marcador de diálogo: travessão fora de palavra, ou hífen simples isolado por espaços. */
    private val dashToken = Regex("(?<![\\p{L}\\p{N}])[$DASHES]|(?:^|(?<=\\s))-(?=\\s)")
    private val leadingDash = Regex("^[\\t ]*(?:[$DASHES]|-(?=\\s))")
    private const val ADVERBIO = "(?:(?:\\p{L}+mente|também|então|logo|ainda|de novo|afinal|agora)\\s+)?"
    private val afterName = Regex(
        "^[\\s,;:!?$DASHES-]*(?i:$VERB)\\s+$ADVERBIO(?:(?i:a|o|the|el|la)\\s+)?($NAME)"
    )
    private val afterRole = Regex(
        "^[\\s,;:!?$DASHES-]*(?i:$VERB)\\s+$ADVERBIO(?i:o|a|um|uma|the|el|la|un|una)\\s+(?i:($ROLE))\\b"
    )
    private val afterNameVerb = Regex("^[\\s,;:!?$DASHES-]*($NAME)\\s+$ADVERBIO(?i:$VERB)")
    private val afterRoleVerb = Regex(
        "^[\\s,;:!?$DASHES-]*(?i:o|a|um|uma|the|el|la|un|una)\\s+(?i:($ROLE))\\s+$ADVERBIO(?i:$VERB)"
    )
    private val afterPronounVerb = Regex("^[\\s,;:!?$DASHES-]*(?i:($PRONOUN))\\s+$ADVERBIO(?i:$VERB)")
    private val afterFirstPerson = Regex(
        "^[\\s,;:!?$DASHES-]*(?:(?i:$VERB)\\s+(?i:eu)\\b|(?i:$VERBS_1P)\\b|" +
            "(?i:eu)\\s+$ADVERBIO(?i:(?:$VERB|$VERBS_1P))\\b)"
    )
    private val afterCommonSubject = Regex(
        "^[\\s,;:!?$DASHES-]*(?i:o|a|os|as|um|uma)\\s+\\p{L}+(?:\\s+\\p{L}+)?\\s+$ADVERBIO(?i:$VERB)\\b"
    )
    private val afterPronoun = Regex("^[\\s,;:!?$DASHES-]*(?i:$VERB)\\s+$ADVERBIO(?i:($PRONOUN))\\b")
    private val beforeName = Regex("($NAME)\\s+$ADVERBIO(?i:$VERB)\\s*[:;,$DASHES-]?\\s*$")
    private val beforePronoun = Regex("(?i:\\b($PRONOUN))\\s+$ADVERBIO(?i:$VERB)\\s*[:;,$DASHES-]?\\s*$")
    /** Fim de frase; o ponto de "Sr." não conta. */
    private val sentenceBreak = Regex("(?<=[.!?…])(?<!\\b$TITLE_ABBREVIATION)\\s+")
    private val leadingTitle = Regex("^$TITLE")

    /** Palavras que abrem frase com maiúscula mas não são nomes. */
    private val stopTokens = setOf(
        "ele", "ela", "eles", "elas", "eu", "tu", "voce", "nos", "entao", "mas", "e", "o", "a", "os", "as",
        "um", "uma", "he", "she", "they", "i", "we", "you", "it", "the", "el", "la", "ella", "ninguem",
        "alguem", "todos", "agora", "depois", "assim", "porem", "quando", "enquanto", "ai", "ali", "and", "but",
        "then", "so", "y", "pero", "entonces", "quer", "nao", "bem", "ah", "oh", "oi", "ei", "ola", "vamos",
        "quero", "sabe", "isso", "so", "humm", "hum", "ora", "oral", "pois", "sim", "claro", "talvez", "nunca",
        "sempre", "tudo", "nada", "aqui", "onde", "como", "porque", "quem", "qual", "se", "nem", "ou", "ja",
        "ainda", "muito", "mais", "menos", "bom", "boa", "meu", "minha", "seu", "sua", "nosso", "nossa",
        "este", "esta", "esse", "essa", "aquele", "aquela", "beba", "escute", "olha", "olhe", "veja",
        "venha", "espere", "desculpe", "obrigado", "obrigada", "deus"
    )
    private val titleTokens = setOf(
        "dona", "senhora", "sra", "srta", "senhorita", "seu", "senhor", "sr", "dom", "dr", "dra", "doutor",
        "doutora", "prof", "profa", "d", "professor", "professora", "capitao", "rei", "rainha", "tio", "tia",
        "padre", "frei",
        "lord", "lady", "sir", "mr", "mrs", "ms", "miss", "don"
    )
    private val articleTokens = setOf("o", "a", "the", "el", "la")

    /** Quem fala segundo a atribuição de um trecho: um nome, ou só o gênero de um pronome. */
    private data class Attribution(
        val name: String? = null,
        val pronoun: SpeakerGender? = null,
        /** "disse eu", "falei", "respondi": quem fala é o próprio narrador (romance em 1ª pessoa). */
        val firstPerson: Boolean = false,
        /** Sujeito comum fora do elenco ("a colonial disse"): fala do narrador, sem virar falante recente. */
        val other: Boolean = false
    )

    private data class Part(
        val text: String,
        val speech: Boolean,
        val attribution: Attribution?,
        val unclosedQuote: Boolean = false
    )
    private data class SpeechSpan(
        val containerStart: Int,
        val speechStart: Int,
        val speechEndExclusive: Int,
        val text: String,
        /** Onde a narração continua depois da fala (após o travessão que a fecha, se houver). */
        val resumeAt: Int
    )
    private data class ParsedParagraph(val parts: List<Part>)
    private data class ResolvedPart(val speakerId: String, val confidence: SpeechConfidence)
    private data class AnalysisPass(
        val result: SpeakerAttributionResult,
        val ambiguousParagraphs: Set<Int>
    )

    /** Marca no mapa de correções da IA: a fala é do narrador (ou não dá para saber). */
    const val AI_NARRATOR = ""

    /** Uma fala encontrada no texto: [ordinal] é a posição entre as falas do parágrafo (começa em 1). */
    data class SpeechRef(val paragraphIndex: Int, val ordinal: Int, val text: String)

    /** Trecho de um parágrafo, na ordem do texto, marcado como fala ou narração. */
    data class ParagraphPart(val text: String, val speech: Boolean, val ordinal: Int)

    /** Divide o parágrafo nos mesmos trechos que a análise local usa (falas numeradas a partir de 1). */
    fun partsOf(paragraph: String): List<ParagraphPart> {
        var ordinal = 0
        return parseParagraph(paragraph).parts.map { part ->
            ParagraphPart(part.text, part.speech, if (part.speech) ++ordinal else 0)
        }
    }

    /**
     * Analisa o livro. [aiOverrides] (opcional) traz correções vindas da análise por IA, no formato
     * (índice do parágrafo, nº da fala) → nome de quem fala ([AI_NARRATOR] = narrador); elas têm
     * prioridade sobre a atribuição local, que continua valendo para as falas sem correção.
     */
    fun analyze(
        paragraphs: List<String>,
        maxCharacterSpeakers: Int = MAX_CHARACTER_SPEAKERS,
        aiOverrides: Map<Pair<Int, Int>, String> = emptyMap(),
        edits: SpeakerEdits = SpeakerEdits.EMPTY
    ): SpeakerAttributionResult =
        analyzeInternal(paragraphs, maxCharacterSpeakers, aiOverrides, edits).result

    /**
     * Índices dos parágrafos com pelo menos uma fala de baixa confiança (ambígua) na análise offline.
     * Usado pelo modo híbrido de IA para enviar só o que precisa de desambiguação.
     */
    fun ambiguousDialogueParagraphs(
        paragraphs: List<String>,
        maxCharacterSpeakers: Int = MAX_CHARACTER_SPEAKERS,
        aiOverrides: Map<Pair<Int, Int>, String> = emptyMap(),
        edits: SpeakerEdits = SpeakerEdits.EMPTY
    ): Set<Int> =
        analyzeInternal(paragraphs, maxCharacterSpeakers, aiOverrides, edits).ambiguousParagraphs

    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth")
    private fun analyzeInternal(
        paragraphs: List<String>,
        maxCharacterSpeakers: Int,
        aiOverrides: Map<Pair<Int, Int>, String>,
        edits: SpeakerEdits
    ): AnalysisPass {
        // Correções manuais valem mais que as da IA; fusões trocam o nome antes da contagem de falantes.
        val overrides = aiOverrides + edits.lines
        val parsed = paragraphs.mapIndexed { index, text ->
            val paragraph = parseParagraph(text)
            if (overrides.isEmpty() && edits.aliases.isEmpty()) return@mapIndexed paragraph
            var ordinal = 0
            ParsedParagraph(paragraph.parts.map { part ->
                var current = part
                if (part.speech) {
                    ordinal++
                    overrides[index to ordinal]?.let { name ->
                        current = part.copy(
                            attribution = if (name == AI_NARRATOR) Attribution(firstPerson = true)
                            else Attribution(name = name)
                        )
                    }
                }
                val name = current.attribution?.name
                val merged = name?.let { edits.aliases[speakerId(it)] }
                if (merged != null) current.copy(attribution = current.attribution?.copy(name = merged)) else current
            })
        }

        // Coleta inicial para auto-fusão conservadora de variantes (ex.: "Fitzwilliam Darcy" ↔ "Sr. Darcy").
        val rawCounts = linkedMapOf<String, Int>()
        val namesById = linkedMapOf<String, MutableSet<String>>()
        val rawDisplayNames = linkedMapOf<String, String>()
        parsed.forEach { paragraph ->
            paragraph.parts.forEach partLoop@{ part ->
                val name = part.attribution?.name ?: return@partLoop
                val id = speakerId(name)
                rawCounts[id] = (rawCounts[id] ?: 0) + 1
                namesById.getOrPut(id) { linkedSetOf() }.add(name)
                rawDisplayNames.putIfAbsent(id, name)
            }
        }
        val autoAliases = resolverAliasesAutomaticos(namesById, rawCounts, ::simplify, titleTokens)
            .filterKeys { it !in edits.aliases }
        val counts = linkedMapOf<String, Int>()
        val displayNames = linkedMapOf<String, String>()
        rawCounts.forEach { (id, count) ->
            val canonical = autoAliases[id] ?: id
            counts[canonical] = (counts[canonical] ?: 0) + count
            displayNames.putIfAbsent(canonical, rawDisplayNames.getValue(canonical))
        }
        val allowed = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { displayNames[it.key] })
            .take(maxCharacterSpeakers.coerceIn(0, MAX_CHARACTER_SPEAKERS))
            .map { it.key }
        val allowedSet = allowed.toSet()
        val genders = allowed.associateWith { id ->
            edits.genders[id] ?: SpeakerGenderInferrer.infer(displayNames.getValue(id), paragraphs)
        }

        // Resolução em ordem de leitura, com memória de cena, vocativos e continuação de aspas.
        val recent = ArrayDeque<String>()
        var lastDialogueIndex = -SCENE_MAX_GAP - 1
        var announced: Attribution? = null
        var addressedSpeaker: String? = null
        var addressedAtIndex = -ALTERNATION_MAX_GAP - 1
        var unclosedSpeaker: String? = null
        var unclosedConfidence = SpeechConfidence.AMBIGUOUS
        val ambiguousParagraphs = linkedSetOf<Int>()

        val speakerIdsByParagraph = parsed.mapIndexed { index, paragraph ->
            if (ehQuebraDeCena(paragraphs[index]) || index - lastDialogueIndex > SCENE_MAX_GAP) {
                recent.clear()
                addressedSpeaker = null
                unclosedSpeaker = null
            }
            val startsWithSpeech = paragraph.parts.firstOrNull()?.speech == true
            // O anúncio vale só para o parágrafo imediatamente seguinte.
            val announcement = announced.takeIf { startsWithSpeech }
            announced = paragraph.parts.takeIf { it.none { part -> part.speech } }
                ?.let { announcedSpeaker(paragraphs[index]) }
            val paragraphHasAttribution = paragraph.parts.any { it.attribution != null }
            val previousWasDialogue = index - lastDialogueIndex <= ALTERNATION_MAX_GAP
            val vocativoValido = addressedSpeaker?.takeIf {
                startsWithSpeech && !paragraphHasAttribution && index - addressedAtIndex <= ALTERNATION_MAX_GAP
            }
            val continuaAspas = unclosedSpeaker
                ?.takeIf { startsWithSpeech && !paragraphHasAttribution && comecaComAspasAbertas(paragraphs[index]) }
            var paragraphSpeaker: String? = null
            var paragraphConfidence = SpeechConfidence.AMBIGUOUS
            var lastResolvedInParagraph: String? = null

            val resolvedParts = paragraph.parts.mapIndexed partLoop@{ partIndex, part ->
                if (!part.speech) return@partLoop ResolvedPart(NARRATOR_ID, SpeechConfidence.HIGH)
                val attribution = part.attribution ?: announcement?.takeIf { partIndex == 0 }
                val pronoun = attribution?.pronoun
                val explicitName = attribution?.name
                val resolvedPair: Pair<String?, SpeechConfidence> = when {
                    attribution?.firstPerson == true || attribution?.other == true ->
                        NARRATOR_ID to SpeechConfidence.HIGH
                    explicitName != null -> {
                        val rawId = speakerId(explicitName)
                        val canonical = autoAliases[rawId] ?: rawId
                        canonical.takeIf { it in allowedSet } to SpeechConfidence.HIGH
                    }
                    partIndex == 0 && continuaAspas != null ->
                        continuaAspas to unclosedConfidence
                    pronoun != null -> {
                        val candidatos = recent.filter { genders[it] == pronoun }
                        val conf = if (candidatos.size == 1) SpeechConfidence.HIGH else SpeechConfidence.AMBIGUOUS
                        candidatos.lastOrNull() to conf
                    }
                    else -> {
                        val vizinho = neighbourSubject(paragraph.parts, partIndex, allowedSet, displayNames)
                        when {
                            vizinho != null -> vizinho to SpeechConfidence.AMBIGUOUS
                            paragraphSpeaker != null -> paragraphSpeaker to paragraphConfidence
                            vocativoValido != null -> vocativoValido to SpeechConfidence.AMBIGUOUS
                            else -> alternation(
                                recent,
                                startsWithSpeech && !paragraphHasAttribution && previousWasDialogue
                            ) to SpeechConfidence.AMBIGUOUS
                        }
                    }
                }
                val (resolved, confidence) = resolvedPair
                if (confidence == SpeechConfidence.AMBIGUOUS) ambiguousParagraphs += index
                if (resolved != null) {
                    paragraphSpeaker = resolved
                    paragraphConfidence = confidence
                    lastResolvedInParagraph = resolved
                    if (attribution?.other != true) {
                        recent.remove(resolved)
                        recent.add(resolved)
                        lastDialogueIndex = index
                    }
                    if (resolved != NARRATOR_ID) {
                        val vocativo = detectarVocativo(
                            part.text, resolved, allowedSet, displayNames
                        ) { leadingTitle.replaceFirst(it, "") }
                        if (vocativo != null) {
                            addressedSpeaker = vocativo
                            addressedAtIndex = index
                        } else if (addressedSpeaker == resolved) {
                            addressedSpeaker = null
                        }
                    }
                }
                ResolvedPart(resolved ?: NARRATOR_ID, confidence)
            }
            if (paragraph.parts.lastOrNull()?.unclosedQuote == true && lastResolvedInParagraph != null) {
                unclosedSpeaker = lastResolvedInParagraph
                unclosedConfidence = paragraphConfidence
            } else {
                unclosedSpeaker = null
            }
            resolvedParts.map { it.speakerId }
        }

        val speakers = allowed.map { id -> DetectedSpeaker(id, displayNames.getValue(id), counts.getValue(id)) }
        val mapped = parsed.mapIndexed { index, paragraph ->
            val ids = speakerIdsByParagraph[index]
            val segments = paragraph.parts.mapIndexed { partIndex, part -> SpeakerSegment(ids[partIndex], part.text) }
                .fold(mutableListOf<SpeakerSegment>()) { acc, next ->
                    val previous = acc.lastOrNull()
                    if (previous != null && previous.speakerId == next.speakerId) {
                        acc[acc.lastIndex] = previous.copy(text = "${previous.text} ${next.text}".trim())
                    } else if (next.text.isNotBlank()) {
                        acc += next.copy(text = next.text.trim())
                    }
                    acc
                }
            ParagraphSpeakerSegments(index, segments, paragraphs[index])
        }
        return AnalysisPass(SpeakerAttributionResult(speakers, mapped), ambiguousParagraphs)
    }

    /** Diálogo de dois: a fala sem atribuição é do interlocutor do último falante. */
    private fun alternation(recent: ArrayDeque<String>, applicable: Boolean): String? {
        if (!applicable || recent.size < 2) return null
        val last = recent.last()
        return recent.lastOrNull { it != last }
    }

    /** "Maria olhou para ele. “Vamos.”" / "“Vamos.” Maria sorriu." — sujeito conhecido na frase vizinha. */
    private fun neighbourSubject(
        parts: List<Part>,
        partIndex: Int,
        allowed: Set<String>,
        displayNames: Map<String, String>
    ): String? {
        val before = parts.getOrNull(partIndex - 1)?.takeIf { !it.speech }
            ?.text?.split(sentenceBreak)?.lastOrNull()
        val after = parts.getOrNull(partIndex + 1)?.takeIf { !it.speech }
            ?.text?.split(sentenceBreak)?.firstOrNull()
        return listOf(before, after).firstNotNullOfOrNull { sentence ->
            sentence?.let { startingSubject(it, allowed, displayNames) }
        }
    }

    private fun startingSubject(sentence: String, allowed: Set<String>, displayNames: Map<String, String>): String? {
        // Sem o título dos dois lados: "Sr. Darcy" no elenco é o "Darcy" (ou "o Sr. Darcy") da frase vizinha.
        val trimmed = leadingTitle.replaceFirst(sentence.trimStart(' ', ',', ';', ':', '—', '-'), "")
        return allowed.firstOrNull { id ->
            val name = displayNames[id]?.let { leadingTitle.replaceFirst(it, "") } ?: return@firstOrNull false
            trimmed.startsWith(name) && trimmed.getOrNull(name.length)?.let { it.isWhitespace() } == true
        }
    }

    /** Parágrafo sem fala que termina em "Fulano disse:" — anuncia quem fala no parágrafo seguinte. */
    private fun announcedSpeaker(text: String): Attribution? {
        val tail = text.takeLast(110)
        beforeName.find(tail)?.groupValues?.getOrNull(1)?.let { cleanName(it) }?.let { return it }
        beforePronoun.find(tail)?.groupValues?.getOrNull(1)?.let { return pronounAttribution(it) }
        return null
    }

    private fun parseParagraph(text: String): ParsedParagraph {
        if (text.isBlank()) return ParsedParagraph(emptyList())
        val quoted = quotedSpeech.findAll(text).map { match ->
            SpeechSpan(match.range.first, match.range.first, match.range.last + 1, match.value, match.range.last + 1)
        }.toList()
        val dashed = dashSpans(text, quoted)
        val parts = mutableListOf<Part>()
        if (quoted.isEmpty() && dashed.isEmpty() && detectarFalaAspasSemFechamento(text)) {
            parts += Part(text.trim(), speech = true, attribution = null, unclosedQuote = true)
        } else {
            val spans = (quoted + dashed).sortedBy { it.containerStart }
            var cursor = 0
            spans.forEach { span ->
                if (span.containerStart < cursor) return@forEach
                addPart(parts, false, null, text.substring(cursor, span.containerStart))
                val before = text.substring(maxOf(0, span.speechStart - 100), span.speechStart)
                val after = text.substring(
                    span.speechEndExclusive,
                    minOf(text.length, span.speechEndExclusive + 101)
                )
                addPart(parts, true, attributionAfter(after) ?: attributionBefore(before), span.text)
                cursor = span.resumeAt
            }
            addPart(parts, false, null, text.substring(cursor))
            if (parts.isEmpty()) addPart(parts, false, null, text)
        }
        return ParsedParagraph(parts)
    }

    /**
     * Falas marcadas por travessão. Em toda linha que ABRE com marcador, os marcadores alternam
     * abre/fecha: `― A ― disse Cob. ― B` tem duas falas (A e B), a segunda no meio da linha.
     */
    private fun dashSpans(text: String, quoted: List<SpeechSpan>): List<SpeechSpan> {
        val result = mutableListOf<SpeechSpan>()
        var lineStart = 0
        while (lineStart <= text.length) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) text.length else newline
            val line = text.substring(lineStart, lineEnd)
            if (leadingDash.containsMatchIn(line)) {
                val tokens = dashToken.findAll(line).map { it.range }.toList()
                var k = 0
                while (k < tokens.size) {
                    val open = tokens[k]
                    val close = tokens.getOrNull(k + 1)
                    val raw = line.substring(open.last + 1, close?.first ?: line.length)
                    val spoken = raw.trim()
                    if (spoken.isNotEmpty()) {
                        val start = lineStart + open.last + 1 + raw.indexOf(spoken)
                        val endExclusive = start + spoken.length
                        if (quoted.none { it.speechStart in start until endExclusive }) {
                            result += SpeechSpan(
                                containerStart = lineStart + open.first,
                                speechStart = start,
                                speechEndExclusive = endExclusive,
                                text = spoken,
                                resumeAt = lineStart + (close?.last?.plus(1) ?: line.length)
                            )
                        }
                    }
                    k += 2
                }
            }
            if (lineEnd >= text.length) break
            lineStart = lineEnd + 1
        }
        return result
    }

    private fun attributionAfter(context: String): Attribution? {
        afterFirstPerson.find(context)?.let { return Attribution(firstPerson = true) }
        afterName.find(context)?.groupValues?.getOrNull(1)?.let { cleanName(it) }?.let { return it }
        afterRole.find(context)?.groupValues?.getOrNull(1)?.let { return roleAttribution(context, it) }
        afterNameVerb.find(context)?.groupValues?.getOrNull(1)?.let { cleanName(it) }?.let { return it }
        afterRoleVerb.find(context)?.groupValues?.getOrNull(1)?.let { return roleAttribution(context, it) }
        // Sujeito comum que não é papel conhecido nem personagem do elenco: fica com o narrador.
        if (afterCommonSubject.containsMatchIn(context)) return Attribution(other = true)
        afterPronoun.find(context)?.groupValues?.getOrNull(1)?.let { return pronounAttribution(it) }
        afterPronounVerb.find(context)?.groupValues?.getOrNull(1)?.let { return pronounAttribution(it) }
        return null
    }

    private fun attributionBefore(context: String): Attribution? {
        beforeName.find(context)?.groupValues?.getOrNull(1)?.let { cleanName(it) }?.let { return it }
        beforePronoun.find(context)?.groupValues?.getOrNull(1)?.let { return pronounAttribution(it) }
        return null
    }

    /** "o velho" / "uma voz" → personagem "O velho" / "A voz" (unifica artigo indefinido com definido). */
    private fun roleAttribution(context: String, role: String): Attribution {
        val rawArticle = Regex(
            "(?i)\\b(o|a|um|uma|the|el|la|un|una)\\s+${Regex.escape(role)}"
        ).find(context)?.groupValues?.get(1)?.lowercase() ?: "o"
        val article = when (rawArticle) {
            "um" -> "O"
            "uma" -> "A"
            "un" -> "El"
            "una" -> "La"
            else -> rawArticle.replaceFirstChar { it.uppercase() }
        }
        return Attribution(name = "$article ${role.lowercase()}")
    }

    private fun pronounAttribution(token: String): Attribution? = when (simplify(token)) {
        "ele", "he", "el" -> Attribution(pronoun = SpeakerGender.MALE)
        "ela", "she", "ella" -> Attribution(pronoun = SpeakerGender.FEMALE)
        else -> null
    }

    /** Tira palavras de abertura de frase ("Então Maria" → "Maria"); só pronome vira atribuição por gênero. */
    private fun cleanName(raw: String): Attribution? {
        val tokens = raw.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        var index = 0
        var pronoun: Attribution? = null
        while (index < tokens.size && simplify(tokens[index]) in stopTokens) {
            pronoun = pronoun ?: pronounAttribution(tokens[index])
            index++
        }
        val name = tokens.drop(index).joinToString(" ")
        return when {
            name.isNotBlank() -> Attribution(name = name)
            else -> pronoun
        }
    }

    private fun addPart(target: MutableList<Part>, speech: Boolean, attribution: Attribution?, text: String) {
        val normalized = text.trim()
        if (normalized.isNotEmpty()) target += Part(normalized, speech, attribution)
    }

    private fun simplify(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Identidade estável: "Dona Maria", "Maria" e "Maria Clara" são o mesmo personagem. */
    /** Id estável de um personagem a partir do nome (usado também pelas fusões manuais). */
    fun idOf(name: String): String = speakerId(name)

    private fun speakerId(name: String): String {
        val tokens = name.trim().split(Regex("\\s+")).map { simplify(it).trimEnd('.') }.filter { it.isNotBlank() }
        val key = when {
            tokens.isEmpty() -> "unknown"
            tokens.first() in articleTokens -> tokens.joinToString("-")
            else -> tokens.dropWhile { it in titleTokens && tokens.size > 1 }.firstOrNull() ?: tokens.first()
        }
        val slug = key.replace(Regex("[^a-z0-9\\-]+"), "-").trim('-')
        return "character:${slug.ifBlank { "unknown" }}"
    }
}
