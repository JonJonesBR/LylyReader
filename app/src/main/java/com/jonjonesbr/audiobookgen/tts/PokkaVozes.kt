package com.jonjonesbr.audiobookgen.tts

/**
 * Vozes do Pokka. Dois pacotes (Mini e 421M) trazem as mesmas 23 vozes, que soam diferente em cada um.
 * Os vetores `.f32` ficam em `assets/pokka/` e são compartilhados pelos dois pacotes.
 */
internal object PokkaVozes {
    const val PACOTE_MINI = "pokka-mini"
    const val PACOTE_421M = "pokka-421m"
    const val PREFIXO = "pokka-"
    const val SAMPLE_RATE = 24_000

    // Muda a revisão do cache de áudio quando a voz ou o motor mudarem o som gerado.
    const val REVISAO_CACHE = "pokka-v1"
    const val LICENCA = "Apache-2.0"

    val PACOTES: List<String> = listOf(PACOTE_MINI, PACOTE_421M)

    private data class Voz(val codigo: String, val nome: String, val locale: String, val feminina: Boolean)

    private val base: List<Voz> = listOf(
        Voz("pt-alice", "Alice", "pt-BR", true),
        Voz("pt-bruna", "Bruna", "pt-BR", true),
        Voz("pt-iara", "Iara", "pt-BR", true),
        Voz("pt-olivia", "Olívia", "pt-BR", true),
        Voz("pt-valentina", "Valentina", "pt-BR", true),
        Voz("pt-bento", "Bento", "pt-BR", false),
        Voz("pt-caetano", "Caetano", "pt-BR", false),
        Voz("pt-raul", "Raul", "pt-BR", false),
        Voz("pt-vicente", "Vicente", "pt-BR", false),
        Voz("pt-tomas", "Tomás", "pt-BR", false),
        Voz("en-audrey", "Audrey", "en-US", true),
        Voz("en-paige", "Paige", "en-US", true),
        Voz("en-ingrid", "Ingrid", "en-US", true),
        Voz("en-phoebe", "Phoebe", "en-GB", true),
        Voz("en-calvin", "Calvin", "en-US", false),
        Voz("en-nolan", "Nolan", "en-US", false),
        Voz("en-casper", "Casper", "en-US", false),
        Voz("en-alistair", "Alistair", "en-GB", false),
        Voz("en-felix", "Felix", "en-GB", false),
        Voz("en-barnaby", "Barnaby", "en-GB", false),
        Voz("en-lachlan", "Lachlan", "en-AU", false),
        Voz("es-paloma", "Paloma", "es-MX", true),
        Voz("es-matias", "Matías", "es-MX", false),
    )

    data class Spec(
        val pacoteId: String,
        val codigo: String,
        val nome: String,
        val locale: String,
        val feminina: Boolean,
    ) {
        /** Id da voz na lista e no áudio: pacote mais código, como "pokka-mini-pt-alice". */
        val voiceId: String get() = "$pacoteId-$codigo"

        /** Idioma do motor ("pt", "en" ou "es"): o locale antes do hífen. */
        val idioma: String get() = locale.substringBefore('-')

        /** Variedade para o motor: o próprio locale em português e inglês; nula em espanhol. */
        val variedade: String? get() = if (idioma == "es") null else locale

        /** Caminho do vetor de voz em `assets`. */
        val asset: String get() = "pokka/$codigo.f32"
    }

    /** As 23 vozes do Mini, depois as 23 do 421M. */
    val todas: List<Spec> = PACOTES.flatMap { pacote ->
        base.map { Spec(pacote, it.codigo, it.nome, it.locale, it.feminina) }
    }

    fun doPacote(pacoteId: String): List<Spec> = todas.filter { it.pacoteId == pacoteId }

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    fun ehPokka(voiceId: String): Boolean = voiceId.startsWith(PREFIXO)

    fun eh421M(voiceId: String): Boolean = voiceId.startsWith("$PACOTE_421M-")
}
