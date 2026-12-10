package com.jonjonesbr.audiobookgen.tts

/**
 * Catálogo dos pacotes e vozes KittenTTS 2 (`Pico` 7,2M, `Nano` 17M e `Mini` 82M INT4, Apache-2.0)
 * nos idiomas `pt-BR`, `en-US` e `es-ES`.
 */
@Suppress("MagicNumber") // tamanhos em bytes/MB e número de threads por pacote
internal object KittenVozes {
    const val PACOTE_PICO_PT = "kitten-pico-pt"
    const val PACOTE_PICO_EN = "kitten-pico-en"
    const val PACOTE_PICO_ES = "kitten-pico-es"
    const val PACOTE_NANO_PT = "kitten-nano-pt"
    const val PACOTE_NANO_EN = "kitten-nano-en"
    const val PACOTE_NANO_ES = "kitten-nano-es"
    const val PACOTE_MINI = "kitten-mini"

    const val SAMPLE_RATE = KittenTokens.SAMPLE_RATE
    const val LICENCA = "Apache-2.0"

    private const val BASE_PICO = "https://huggingface.co/KittenML/kitten-tts-2-pico/resolve/main"
    private const val BASE_NANO = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/main"
    private const val BASE_MINI = "https://huggingface.co/KittenML/kitten-tts-2-mini/resolve/main"

    data class Pacote(
        val id: String,
        val subdir: String,
        val urlBase: String,
        val modelo: String,
        val sha256Arquivos: Map<String, String>,
        val arquivos: List<String>,
        val bytesEstimados: Long,
        val tamanhoDownloadMb: Int,
        val threads: Int,
        val usarArena: Boolean,
        val revisaoCache: String,
    )

    data class Spec(
        val voiceId: String,
        val pacoteId: String,
        val chaveVoz: String,
        val nomeExibicao: String,
        val idiomaTag: String,
        val vozEspeak: String,
        val arquivoVozes: String,
        val masculina: Boolean,
        val familia: String,
    )

    val pacotes: List<Pacote> = listOf(
        Pacote(
            id = PACOTE_PICO_PT,
            subdir = "kitten/pico-pt",
            urlBase = BASE_PICO,
            modelo = "kitten_tts_2_pico_pt.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_pico_pt.onnx" to "868599329a26a906c2c77f2a5c1e7e3ebef9be7a2f22c95e5c2d272592c13feb",
                "voices_pt.npz" to "8fcc5244c6e9a6ba48e7c80bf2de490203b75729f2e905abaabce95d74f36ad7",
            ),
            arquivos = listOf("kitten_tts_2_pico_pt.onnx", "voices_pt.npz", "vocab.json"),
            bytesEstimados = 10_044_800L,
            tamanhoDownloadMb = 10,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-pico-pt-1",
        ),
        Pacote(
            id = PACOTE_PICO_EN,
            subdir = "kitten/pico-en",
            urlBase = BASE_PICO,
            modelo = "kitten_tts_2_pico_en.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_pico_en.onnx" to "1968e082b71154a1e0e64ebea01d659b75683729b23869d021e183364dcd338a",
                "voices_en.npz" to "48496124eef320b70ccf741d871e401889597d5e14e15e6b2116bdc6100f1a0c",
            ),
            arquivos = listOf("kitten_tts_2_pico_en.onnx", "voices_en.npz", "vocab.json"),
            bytesEstimados = 10_044_800L,
            tamanhoDownloadMb = 10,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-pico-en-1",
        ),
        Pacote(
            id = PACOTE_PICO_ES,
            subdir = "kitten/pico-es",
            urlBase = BASE_PICO,
            modelo = "kitten_tts_2_pico_es.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_pico_es.onnx" to "ebb705619f5c3aa8e51b5dc18fe197ad2a4eb016137cb1dad1de81593baa7bee",
                "voices_es.npz" to "832e908c27bc7f8e63dbd96e2a9b15c8e45c7c67b9fe2aff27435887ea2e7c07",
            ),
            arquivos = listOf("kitten_tts_2_pico_es.onnx", "voices_es.npz", "vocab.json"),
            bytesEstimados = 10_044_800L,
            tamanhoDownloadMb = 10,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-pico-es-1",
        ),
        Pacote(
            id = PACOTE_NANO_PT,
            subdir = "kitten/nano-pt",
            urlBase = BASE_NANO,
            modelo = "kitten_tts_2_nano_pt.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_nano_pt.onnx" to "e7797db01877d02941b755801161b209884f76648386fffdefb4fd889b550152",
                "voices_pt.npz" to "080d85a7f4d3b3ab5deb83bd7f4ba3278ef040a0be86b743ca80ad4a9e277807",
            ),
            arquivos = listOf("kitten_tts_2_nano_pt.onnx", "voices_pt.npz", "vocab.json"),
            bytesEstimados = 19_456_100L,
            tamanhoDownloadMb = 19,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-nano-pt-1",
        ),
        Pacote(
            id = PACOTE_NANO_EN,
            subdir = "kitten/nano-en",
            urlBase = BASE_NANO,
            modelo = "kitten_tts_2_nano_en.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_nano_en.onnx" to "3a63a18b3f5cb1dbd99d7f53cb60fdb995e23a21e98d21f9f32d378668dab98e",
                "voices_en.npz" to "8dd673489b0130f23dd32d8c8b7cd49cf454cad029eaa6f0cd8c0f386c374e3e",
            ),
            arquivos = listOf("kitten_tts_2_nano_en.onnx", "voices_en.npz", "vocab.json"),
            bytesEstimados = 22_591_000L,
            tamanhoDownloadMb = 23,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-nano-en-1",
        ),
        Pacote(
            id = PACOTE_NANO_ES,
            subdir = "kitten/nano-es",
            urlBase = BASE_NANO,
            modelo = "kitten_tts_2_nano_es.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_nano_es.onnx" to "7efddfea453df71990aa8f89ba2cebb9d2e5cdba87175055cbb6af5e1079e9fa",
                "voices_es.npz" to "e88542f65387a9b00700ba0b65361ac6329cfc35a97386a6cd232267f8e50052",
            ),
            arquivos = listOf("kitten_tts_2_nano_es.onnx", "voices_es.npz", "vocab.json"),
            bytesEstimados = 19_456_100L,
            tamanhoDownloadMb = 19,
            threads = 4,
            usarArena = false,
            revisaoCache = "kitten-nano-es-1",
        ),
        Pacote(
            id = PACOTE_MINI,
            subdir = "kitten/mini",
            urlBase = BASE_MINI,
            modelo = "kitten_tts_2_mini_int4.onnx",
            sha256Arquivos = mapOf(
                "kitten_tts_2_mini_int4.onnx" to "1b81e037d2381934d1c3d13dd63b5cbf7243cf78273d4135b5aa7288ff93d2a8",
                "voices_pt.npz" to "83dc34bca3e2c454548d8d63cda7830aa22748cc1a0643fa5bdac445fe8f4f57",
                "voices_en.npz" to "5c18573d075f53f6f218c2056dfc84ad10e976e81e23d55e5a7a6adc6e9135a4",
                "voices_es.npz" to "3de943ddab5eeced04a42c732d39152802df01fd94f194181a7bc5bd60d52c3b",
            ),
            arquivos = listOf(
                "kitten_tts_2_mini_int4.onnx", "voices_pt.npz", "voices_en.npz", "voices_es.npz", "vocab.json",
            ),
            bytesEstimados = 66_802_100L,
            tamanhoDownloadMb = 67,
            threads = 2,
            usarArena = true,
            revisaoCache = "kitten-mini-int4-1",
        ),
    )

    @Suppress("LongParameterList")
    private fun vozes(
        pacoteId: String,
        prefixoId: String,
        familia: String,
        idiomaTag: String,
        vozEspeak: String,
        arquivoVozes: String,
        itens: List<Triple<String, String, Boolean>>,
    ): List<Spec> = itens.map { (chave, nome, masculina) ->
        Spec(
            voiceId = "$prefixoId-$chave",
            pacoteId = pacoteId,
            chaveVoz = chave,
            nomeExibicao = nome,
            idiomaTag = idiomaTag,
            vozEspeak = vozEspeak,
            arquivoVozes = arquivoVozes,
            masculina = masculina,
            familia = familia,
        )
    }

    private val PICO_PT = vozes(
        PACOTE_PICO_PT, "kitten-pico-pt", "Pico", "pt-BR", "pt-br", "voices_pt.npz",
        listOf(
            Triple("juliana", "Juliana", false),
            Triple("larissa", "Larissa", false),
            Triple("gustavo", "Gustavo", true),
            Triple("caio", "Caio", true),
        ),
    )
    private val PICO_EN = vozes(
        PACOTE_PICO_EN, "kitten-pico-en", "Pico", "en-US", "en-us", "voices_en.npz",
        listOf(
            Triple("eleanor", "Eleanor", false),
            Triple("edith", "Edith", false),
            Triple("otis", "Otis", true),
            Triple("frank", "Frank", true),
        ),
    )
    private val PICO_ES = vozes(
        PACOTE_PICO_ES, "kitten-pico-es", "Pico", "es-ES", "es", "voices_es.npz",
        listOf(
            Triple("sofia", "Sofia", false),
            Triple("elena", "Elena", false),
            Triple("pablo", "Pablo", true),
            Triple("mateo", "Mateo", true),
        ),
    )

    private val NANO_PT = vozes(
        PACOTE_NANO_PT, "kitten-nano-pt", "Nano", "pt-BR", "pt-br", "voices_pt.npz",
        listOf(
            Triple("juliana", "Juliana", false),
            Triple("larissa", "Larissa", false),
            Triple("gustavo", "Gustavo", true),
            Triple("caio", "Caio", true),
        ),
    )
    private val NANO_EN = vozes(
        PACOTE_NANO_EN, "kitten-nano-en", "Nano", "en-US", "en-us", "voices_en.npz",
        listOf(
            Triple("eleanor", "Eleanor", false),
            Triple("martha", "Martha", false),
            Triple("serena", "Serena", false),
            Triple("iris", "Iris", false),
            Triple("grace", "Grace", false),
            Triple("edith", "Edith", false),
            Triple("otis", "Otis", true),
            Triple("vincent", "Vincent", true),
            Triple("max", "Max", true),
            Triple("danny", "Danny", true),
        ),
    )
    private val NANO_ES = vozes(
        PACOTE_NANO_ES, "kitten-nano-es", "Nano", "es-ES", "es", "voices_es.npz",
        listOf(
            Triple("sofia", "Sofia", false),
            Triple("elena", "Elena", false),
            Triple("pablo", "Pablo", true),
            Triple("mateo", "Mateo", true),
        ),
    )

    private val MINI_PERSONAGENS_COMUNS = listOf(
        Triple("eleanor", "Eleanor", false),
        Triple("martha", "Martha", false),
        Triple("serena", "Serena", false),
        Triple("iris", "Iris", false),
        Triple("grace", "Grace", false),
        Triple("edith", "Edith", false),
        Triple("diana", "Diana", false),
        Triple("otis", "Otis", true),
        Triple("vincent", "Vincent", true),
    )
    private val MINI_PT = vozes(
        PACOTE_MINI, "kitten-mini-pt", "Mini", "pt-BR", "pt-br", "voices_pt.npz",
        listOf(
            Triple("beatriz", "Beatriz", false),
            Triple("camila", "Camila", false),
            Triple("rafael", "Rafael", true),
            Triple("thiago", "Thiago", true),
        ) + MINI_PERSONAGENS_COMUNS,
    )
    private val MINI_EN = vozes(
        PACOTE_MINI, "kitten-mini-en", "Mini", "en-US", "en-us", "voices_en.npz",
        MINI_PERSONAGENS_COMUNS + listOf(
            Triple("max", "Max", true),
            Triple("danny", "Danny", true),
        ),
    )
    private val MINI_ES = vozes(
        PACOTE_MINI, "kitten-mini-es", "Mini", "es-ES", "es", "voices_es.npz",
        listOf(
            Triple("lucia", "Lucia", false),
            Triple("carmen", "Carmen", false),
            Triple("javier", "Javier", true),
            Triple("diego", "Diego", true),
        ) + MINI_PERSONAGENS_COMUNS,
    )

    val todas: List<Spec> = PICO_PT + PICO_EN + PICO_ES +
        NANO_PT + NANO_EN + NANO_ES +
        MINI_PT + MINI_EN + MINI_ES

    private val porId: Map<String, Spec> = todas.associateBy { it.voiceId }
    private val pacotesPorId: Map<String, Pacote> = pacotes.associateBy { it.id }

    fun spec(voiceId: String): Spec? = porId[voiceId]

    fun ehKitten(voiceId: String): Boolean = porId.containsKey(voiceId)

    fun pacote(pacoteId: String): Pacote? = pacotesPorId[pacoteId]

    fun pacoteDaVoz(voiceId: String): String? = porId[voiceId]?.pacoteId

    fun bytesDoPacote(pacoteId: String): Long = pacotesPorId[pacoteId]?.bytesEstimados ?: 0L

    fun revisaoCache(voiceId: String): String? = pacoteDaVoz(voiceId)?.let { pacotesPorId[it]?.revisaoCache }
}
