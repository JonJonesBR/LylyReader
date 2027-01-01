package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.tts.PhononVozes
import com.jonjonesbr.audiobookgen.tts.PokkaVozes
import com.jonjonesbr.audiobookgen.util.VoiceOption
import java.text.Normalizer

enum class SpeakerGender { MALE, FEMALE, UNKNOWN }

/**
 * Gênero PROVÁVEL de um personagem a partir do artigo ("O velho", "A voz"), títulos, nomes comuns
 * (PT/EN/ES), pistas contextuais no texto (preposições contraídas, predicativos, pronomes na frase
 * seguinte, reflexivos) e terminação. Na dúvida devolve [SpeakerGender.UNKNOWN], nunca chuta.
 */
object SpeakerGenderInferrer {
    private val femaleTitles = setOf(
        "dona", "senhora", "sra", "srta", "senhorita", "rainha", "princesa", "tia", "mae", "madre",
        "irma", "condessa", "duquesa", "baronesa", "lady", "miss", "mrs", "ms", "senora",
        "dra", "doutora", "profa", "professora"
    )
    private val maleTitles = setOf(
        "seu", "senhor", "sr", "rei", "principe", "tio", "pai", "padre", "frei", "conde", "duque",
        "barao", "lord", "sir", "mr", "don", "dom", "senor", "dr", "doutor", "prof", "professor",
        "capitao", "coronel", "general", "sargento", "tenente", "major", "almirante", "xerife"
    )
    private val femaleNames = setOf(
        "isabel", "raquel", "ruth", "rute", "beatriz", "liz", "carmen", "mercedes", "ester", "esther",
        "rachel", "elizabeth", "jennifer", "karen", "lois", "hazel", "iris", "abigail", "dolores",
        "socorro", "consuelo", "luz", "rosario", "pilar", "belen", "ines", "estela", "alice", "aline",
        "eloise", "helen", "ellen", "lauren", "megan", "susan", "sharon", "lilian", "vivian", "miriam",
        "margaret", "catherine", "katherine", "heather", "amber", "claire", "clare", "grace", "chloe",
        "zoe", "emily", "lucy", "mary", "amy", "lily", "molly", "sally", "kelly", "holly", "jenny",
        "betty", "nancy", "wendy", "audrey", "katie", "sophie", "annie", "maggie", "dorothy",
        "stephanie", "natalie", "valerie", "melanie", "charlotte", "scarlett", "violet", "juliet",
        "harriet", "bridget", "janet", "carol", "cheryl", "april", "jill", "gail", "anne", "jane",
        "kate", "rose", "diane", "elaine", "irene", "celine", "simone", "denise", "louise", "nicole",
        "michelle", "naomi", "noemi", "tais", "thais", "lais", "beatrice", "florence", "constance",
        "joyce", "doris", "agnes", "frances", "rocio", "marisol", "flor", "yasmin", "yasmine",
        "evelyn", "madeline", "caroline", "josephine", "brigitte", "colette", "yvette", "juliette"
    )
    private val maleNames = setOf(
        "ford", "arthur", "artur", "marvin", "eddie", "benjy", "frankie", "frank", "ben", "luca",
        "joshua", "noah", "nikita", "jonatas", "matias", "elias", "tobias", "josue", "lucas", "joao",
        "davi", "david", "miguel", "rafael", "gabriel", "samuel", "daniel", "manuel", "raul", "andre",
        "felipe", "jose", "jesus", "carlos", "luis", "juan", "pablo", "joe", "jake", "jack", "james",
        "john", "michael", "henry", "george", "harry", "ron", "tom", "peter", "charles", "william",
        "richard", "robert", "edward", "thomas", "patrick", "philip", "kevin", "martin", "simon",
        "stephen", "steven", "oliver", "albert", "alfred", "donald", "douglas", "edgar", "ernest",
        "gordon", "harold", "howard", "hugh", "ian", "ivan", "jacob", "jason", "jeff", "jeremy",
        "jerry", "joseph", "justin", "larry", "leon", "lewis", "liam", "louis", "malcolm", "marcus",
        "matthew", "nathan", "neil", "nelson", "norman", "owen", "ralph", "raymond", "ronald", "roy",
        "russell", "ryan", "scott", "sean", "sebastian", "seth", "stanley", "ted", "trevor", "vincent",
        "walter", "warren", "wayne", "victor", "vitor", "heitor", "igor", "cesar", "oscar", "wagner",
        "roger", "paul", "carl", "eric", "adam", "alan", "brian", "bruce", "clark", "colin", "craig",
        "dean", "derek", "felix", "fred", "greg", "mark", "nick", "matt", "luke", "tim", "diogo",
        "thiago", "tiago", "diego", "henrique", "guilherme", "matheus", "mateus", "vinicius", "caio",
        "bruno", "breno", "jorge", "rodrigo", "ricardo", "eduardo", "fernando", "gustavo", "leandro",
        "leonardo", "marcelo", "marcio", "marcos", "mauricio", "murilo", "otavio", "paulo", "pedro",
        "renato", "roberto", "sergio", "dante", "fabio", "flavio", "julio", "lucio", "mario", "silvio",
        "claudio", "antonio", "francisco", "joaquim", "sebastiao", "ramon", "javier", "andres",
        "hector", "mateo", "nicolas", "santiago", "alejandro"
    )
    private val artigosMasculinos = setOf("o", "el")
    private val artigosFemininos = setOf("a", "la")

    fun infer(speakerName: String, paragraphs: List<String>): SpeakerGender {
        // "D." é dom ou dona: quem diz o gênero é o nome que vem depois.
        val tokens = speakerName.trim().split(Regex("\\s+")).filter { it.isNotBlank() && it != "D." }
        if (tokens.isEmpty()) return SpeakerGender.UNKNOWN
        val first = simplify(tokens.first().trimEnd('.'))
        return generoDireto(first, tokens.size)
            ?: InferenciaGeneroContextual.inferirPorContexto(tokens.first(), paragraphs)
            ?: articleEvidence(tokens.first(), paragraphs)
            ?: generoPorTerminacao(first)
    }

    private fun generoDireto(first: String, totalTokens: Int): SpeakerGender? = when {
        totalTokens >= 2 && first in artigosMasculinos -> SpeakerGender.MALE
        totalTokens >= 2 && first in artigosFemininos -> SpeakerGender.FEMALE
        first in femaleTitles -> SpeakerGender.FEMALE
        first in maleTitles -> SpeakerGender.MALE
        first in femaleNames -> SpeakerGender.FEMALE
        first in maleNames -> SpeakerGender.MALE
        else -> null
    }

    private fun generoPorTerminacao(first: String): SpeakerGender = when {
        first.endsWith("dora") || first.endsWith("triz") || first.endsWith("sora") -> SpeakerGender.FEMALE
        first.endsWith("dor") || first.endsWith("tor") || first.endsWith("sor") -> SpeakerGender.MALE
        first.endsWith("a") -> SpeakerGender.FEMALE
        first.endsWith("o") -> SpeakerGender.MALE
        else -> SpeakerGender.UNKNOWN
    }

    /** "a Marina" ≫ "o Marina" → feminino (e vice-versa); exige pelo menos 2 ocorrências e o dobro. */
    private fun articleEvidence(givenName: String, paragraphs: List<String>): SpeakerGender? {
        val nome = Regex.escape(givenName)
        val feminino = Regex("(?<![\\p{L}])(?:a|la)\\s+$nome(?![\\p{L}])")
        val masculino = Regex("(?<![\\p{L}])(?:o|el)\\s+$nome(?![\\p{L}])")
        var f = 0
        var m = 0
        for (texto in paragraphs) {
            f += feminino.findAll(texto).count()
            m += masculino.findAll(texto).count()
        }
        return when {
            f >= 2 && f >= 2 * m -> SpeakerGender.FEMALE
            m >= 2 && m >= 2 * f -> SpeakerGender.MALE
            else -> null
        }
    }

    private fun simplify(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
}

/** Sugestão de voz e timbre para um personagem; [voice] é null quando nenhuma voz elegível foi encontrada. */
data class SuggestedSpeakerVoice(
    val speaker: DetectedSpeaker,
    val gender: SpeakerGender,
    val voice: VoiceOption?,
    val voiceProfile: PerfilVozPersonagem? = null
)

/**
 * Sugere (nunca aplica) uma voz + perfil opcional de timbre/entonação por personagem usando vozes
 * prontas para uso. Prioriza ESTRITAMENTE o motor do narrador quando ele possui ao menos uma voz
 * compatível com o gênero do personagem (criando variações de timbre/ritmo quando a voz base se
 * repete), sem nunca misturar gêneros nem carregar motores extras à toa. Função pura.
 */
object SpeakerVoiceSuggester {
    @Suppress("LongParameterList")
    fun suggest(
        speakers: List<DetectedSpeaker>,
        genders: Map<String, SpeakerGender>,
        candidates: List<VoiceOption>,
        narratorVoiceId: String?,
        narratorLanguage: String?,
        narratorEngine: String? = null,
        isReady: (VoiceOption) -> Boolean
    ): List<SuggestedSpeakerVoice> {
        val todasProntas = filtrarElegiveis(candidates, narratorLanguage, narratorEngine, isReady)
        val vozNarrador = todasProntas.firstOrNull { it.id == narratorVoiceId }
        val semNarrador = todasProntas.filter { it.id != narratorVoiceId && !deOutroPacote(it, vozNarrador) }

        val usosPorVoz = mutableMapOf<String, Int>()
        val sugestoesPorId = mutableMapOf<String, SuggestedSpeakerVoice>()

        // Personagens com gênero confirmado escolhem primeiro para não perderem vozes raras para UNKNOWN.
        val ordenados = speakers.sortedBy { speaker ->
            if ((genders[speaker.id] ?: SpeakerGender.UNKNOWN) == SpeakerGender.UNKNOWN) 1 else 0
        }
        for (speaker in ordenados) {
            val gender = genders[speaker.id] ?: SpeakerGender.UNKNOWN
            val pool = escolherPool(semNarrador, vozNarrador, gender, narratorEngine)
            val chosen = escolherProximaVoz(pool, usosPorVoz)
            val profile = chosen?.let { voz ->
                val usoAtual = usosPorVoz[voz.id] ?: if (voz.id == narratorVoiceId) 1 else 0
                usosPorVoz[voz.id] = usoAtual + 1
                PerfilVozPersonagem.variacaoParaUso(usoAtual)
            }
            sugestoesPorId[speaker.id] = SuggestedSpeakerVoice(speaker, gender, chosen, profile)
        }
        return speakers.map { sugestoesPorId.getValue(it.id) }
    }

    /**
     * Phonon e Pokka têm dois pacotes com as mesmas vozes. O elenco fica no pacote do narrador: o outro traria a
     * mesma voz dele para um personagem e faria o motor trocar de modelo a cada fala.
     */
    private fun deOutroPacote(voz: VoiceOption, narrador: VoiceOption?): Boolean {
        fun pacote(id: String): String? = PhononVozes.spec(id)?.pacoteId ?: PokkaVozes.spec(id)?.pacoteId
        return narrador != null && voz.engine == narrador.engine && pacote(voz.id) != pacote(narrador.id)
    }

    private fun filtrarElegiveis(
        candidates: List<VoiceOption>,
        narratorLanguage: String?,
        narratorEngine: String?,
        isReady: (VoiceOption) -> Boolean
    ): List<VoiceOption> = candidates
        .filter { !it.isGenerico && !it.precisaBaixarNoSistema && isReady(it) }
        .filter { languageCompatible(it.language, narratorLanguage) }
        .withIndex()
        .sortedWith(
            compareBy(
                { if (narratorEngine != null && it.value.engine == narratorEngine) 0 else 1 },
                { languageRank(it.value.language, narratorLanguage) },
                { it.index }
            )
        )
        .map { it.value }

    /**
     * Mantém o elenco no mesmo motor do narrador sempre que houver ao menos uma voz compatível com
     * o gênero; só recorre a outro motor pronto se o motor do narrador não tiver NENHUMA voz daquele gênero.
     */
    private fun escolherPool(
        semNarrador: List<VoiceOption>,
        vozNarrador: VoiceOption?,
        gender: SpeakerGender,
        narratorEngine: String?
    ): List<VoiceOption> {
        val mesmoMotor = if (narratorEngine != null) {
            semNarrador.filter { it.engine == narratorEngine && genderMatches(it, gender) }
        } else {
            semNarrador.filter { genderMatches(it, gender) }
        }
        val poolBase = when {
            mesmoMotor.isNotEmpty() -> mesmoMotor
            vozNarrador != null &&
                (narratorEngine == null || vozNarrador.engine == narratorEngine) &&
                genderMatches(vozNarrador, gender) -> listOf(vozNarrador)
            else -> semNarrador.filter { genderMatches(it, gender) }
        }
        return ordenarParaGeneroDesconhecido(poolBase, gender, vozNarrador)
    }

    private fun ordenarParaGeneroDesconhecido(
        pool: List<VoiceOption>,
        gender: SpeakerGender,
        vozNarrador: VoiceOption?
    ): List<VoiceOption> {
        if (gender != SpeakerGender.UNKNOWN || pool.size <= 1) return pool
        val generoNarrador = vozNarrador?.takeIf { it.generoConhecido }?.isMale
        return pool.sortedBy { voz ->
            when {
                !voz.generoConhecido -> 0
                generoNarrador != null && voz.isMale == generoNarrador -> 1
                else -> 2
            }
        }
    }

    /** Distribui equilibradamente pelas vozes disponíveis (menor contagem de uso primeiro). */
    private fun escolherProximaVoz(pool: List<VoiceOption>, usosPorVoz: Map<String, Int>): VoiceOption? =
        pool.minByOrNull { usosPorVoz[it.id] ?: 0 }

    private fun genderMatches(voice: VoiceOption, gender: SpeakerGender): Boolean = when (gender) {
        SpeakerGender.UNKNOWN -> true
        SpeakerGender.MALE -> voice.generoConhecido && voice.isMale
        SpeakerGender.FEMALE -> voice.generoConhecido && !voice.isMale
    }

    private fun primary(language: String?): String? =
        language?.split('-', '_')?.firstOrNull()?.lowercase()?.takeIf { it.isNotBlank() }

    private fun languageCompatible(voiceLanguage: String, narratorLanguage: String?): Boolean {
        if (narratorLanguage.isNullOrBlank() || voiceLanguage.equals("multilingual", ignoreCase = true)) return true
        return primary(voiceLanguage) == primary(narratorLanguage)
    }

    /** 0 = mesma região, 1 = mesmo idioma, 2 = multilíngue. */
    private fun languageRank(voiceLanguage: String, narratorLanguage: String?): Int = when {
        narratorLanguage.isNullOrBlank() -> 1
        voiceLanguage.equals(narratorLanguage, ignoreCase = true) -> 0
        voiceLanguage.equals("multilingual", ignoreCase = true) -> 2
        else -> 1
    }
}
