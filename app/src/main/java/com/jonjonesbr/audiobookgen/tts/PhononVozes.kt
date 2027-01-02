@file:Suppress("MaxLineLength")

package com.jonjonesbr.audiobookgen.tts

/**
 * Vozes do Phonon 40M (Gradium), motor "phonon". Os modelos (CC BY-NC 4.0, uso não comercial) vêm
 * do nosso repositório no Hugging Face; as vozes, em Apache-2.0, vêm do `gradium/phonon-voices`
 * numa revisão fixa. Há dois pacotes: o multilíngue ("phonon-40m", 37 vozes) e o só em português
 * ("phonon-40m-pt", 12 vozes com os mesmos arquivos de voz, com ids "phonon-pt-<nome>"). Cada
 * pacote é uma pasta no formato de checkpoint do ptts (config.json, tokenizer.json, model.q8.gguf,
 * default-voice.safetensors e voices/<hashId>.safetensors).
 */
internal object PhononVozes {
    const val PACOTE_ID = "phonon-40m"
    const val PACOTE_PT = "phonon-40m-pt"
    val PACOTES: List<String> = listOf(PACOTE_ID, PACOTE_PT)
    const val SAMPLE_RATE = 24000
    const val LICENCA = "CC-BY-NC-4.0"
    const val REVISAO_CACHE = "phonon-40m-multilingual-q8-v1"
    const val REVISAO_CACHE_PT = "phonon-40m-pt-q8-v1"
    const val PREFIXO = "phonon-"
    private const val PREFIXO_PT_BR = "phonon-ptbr-"
    private const val PREFIXO_PT = "phonon-pt-"

    private const val URL_MODELO =
        "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/phonon/40m-multilingual"
    private const val URL_MODELO_PT =
        "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/97a8b0957a0aacf034b1633e6e5889f16f193069/phonon/40m-pt"
    private const val URL_VOZES =
        "https://huggingface.co/gradium/phonon-voices/resolve/0ee17205f254b5abc43b266c8a0f215565c352f7/voices"
    private const val BYTES_VOZ = 256136L

    /** Uma voz: [hashId] é o nome do arquivo em voices/ e o nome que o ptts conhece. */
    data class Spec(
        val voiceId: String,
        val nome: String,
        /** Idioma de normalização do texto no ptts: "pt", "en" ou "es". */
        val idioma: String,
        val hashId: String,
        val feminina: Boolean,
        val sha256: String,
        val bytes: Long = BYTES_VOZ,
        /** Pacote a que a voz pertence: [PACOTE_ID] ou [PACOTE_PT]. */
        val pacoteId: String = PACOTE_ID,
    )

    /** Um arquivo do pacote, com o caminho relativo à pasta do modelo. [sha256] nulo = só confere o tamanho. */
    data class Arquivo(
        val caminho: String,
        val url: String,
        val bytes: Long,
        val sha256: String?,
    )

    /** As 37 vozes do pacote multilíngue. */
    private val multilingue: List<Spec> = listOf(
        Spec("phonon-ptbr-manuela-lu", "Manuela-Lu", "pt", "KgC2Nqnjj48NUiyV", true, "f6b455eec3ad536c2c8b7b2f18a5620cb46ebf7576a040299fce4de6376ad3a3"),
        Spec("phonon-ptbr-isadora", "Isadora", "pt", "CtNvKUUMrx1h56ih", true, "ad6f5ca7df38abbb15b85a09613b14ebd76d70108d5420e6f21486a6a10154c9"),
        Spec("phonon-ptbr-debora", "Débora", "pt", "K8mj96kYHMy8q3Hb", true, "00d4323db427bb68d8b6eed15b1294840e2037bcabc1d6fe6385191efae414b0"),
        Spec("phonon-ptbr-rafaela", "Rafaela", "pt", "6k6cRt7QJfm5ChrH", true, "96ca40ceb24b3cbbff9868c6a920f6c7ff3d471b76698d8cd8b7c542c38d814f"),
        Spec("phonon-ptbr-clarice", "Clarice", "pt", "sGCMzFIA53ppIngM", true, "edbfd1498e78dab5a1f707c4ff5a169e887741abf4e78d2e9759d242cd32b25c"),
        Spec("phonon-ptbr-flavia", "Flávia", "pt", "gOc90Rjmv5CobHCj", true, "f6e911481dd0bd60a36d77c1883f2f237b5b78275615498764a07456e8685c7c"),
        Spec("phonon-ptbr-davi", "Davi", "pt", "NuUr_x5V90hSHzCJ", false, "593c8c56619008116b30d7ad1bae5433d6834060b5b757e51799574601badd99"),
        Spec("phonon-ptbr-igor", "Igor", "pt", "l7520SIXi14iEamd", false, "044d37978b68c5363e0fda99873c9f657323c350d8351b4d266bf03b2f839c30"),
        Spec("phonon-ptbr-kaua", "Kauã", "pt", "6HftnVU1XqVBJS8t", false, "b0c3223c6de2597e3eef285e9def7998e9861b2056ee4784cddb29174bfc4dc4"),
        Spec("phonon-ptbr-vitor", "Vitor", "pt", "mWgyMRkFED70QxQv", false, "8732e9ed54a3380cf864152d3adfd0ed056af85f5e2f468395244a51a923842e"),
        Spec("phonon-ptbr-otavio", "Otávio", "pt", "JYtmeaysoaR0Wybf", false, "2450c247061a20c202f63caabe4594379a8fc8599f9fcbb28642a2dd3d247ad1"),
        Spec("phonon-ptbr-marcelo", "Marcelo", "pt", "qDeAnE4L4bk0BRz1", false, "842930df459e1d636cdd3414cd60ab2631ebfdff29460a922415e506b1cc5ed1"),
        Spec("phonon-en-zoey", "Zoey", "en", "NbpkqMVS3CJeq2j8", true, "97c7f8c253413574406ab80dd23f49c3ebb2517163b00a9bf86b9c4cf43e7e23"),
        Spec("phonon-en-juniper", "Juniper", "en", "NIWIOv5vTi5eRMj8", true, "444378eb06b7c492b86e8fc7d13e4db1a3c0cf3e68891a960bf6f0a41a13ef35"),
        Spec("phonon-en-everly", "Everly", "en", "vjFyp2BcCyTlUmYb", true, "958ea94da14f46dd48c7f64adac11ed2ad2aa45f7ccd165dfebab5272664402e"),
        Spec("phonon-en-harper", "Harper", "en", "4SZHfMpw-p46Ywgs", true, "6b3da6e2d796a20c51af892c482bd6509fb88267a221aff83c870843dee2a123"),
        Spec("phonon-en-hadley", "Hadley", "en", "bXwrkHhURL1VFJdG", true, "a879938aa9a2df0a8220bdadef88137929f71e887bd91e7db205bd5fa11661d2"),
        Spec("phonon-en-delia", "Delia", "en", "nGzMHMPAWGaJFHOo", true, "a0c3dcb91b2247eca56536be9ae8e8becc1c807b1136c5fe101552d6a155b24a"),
        Spec("phonon-en-easton", "Easton", "en", "LMDIYE0Oa377Qh6Z", false, "45c582673cb20edb04ddcca2b5a8865ddfb0a82599efadb269021e87d20fbdd4"),
        Spec("phonon-en-micah", "Micah", "en", "40QrMVgAxFiUnP9f", false, "0de1098d1051686a138d068e83ff09deb5053328bc74ec9541a1fdb90bfc24da"),
        Spec("phonon-en-trevor", "Trevor", "en", "0zLApsZfVLLNaEGl", false, "dc1341c8937af5534e6bbcc5c0fc5e7c10312229b59061228074f93683fe2261"),
        Spec("phonon-en-russell", "Russell", "en", "_6Aslh2DxfmnRLmP", false, "beae9e4030efce0a935fcb0f807dc0784d598bcaa87ad4aacb047436b1eaa411"),
        Spec("phonon-en-preston", "Preston", "en", "qIxlZ7Ei8KvWlyQH", false, "6e04b84d3ae8751b22bca0a4f63936f9cb648f4f2182b2d0788071ea1c0b68a1"),
        Spec("phonon-en-miles", "Miles", "en", "d9XCyhjo4JhkHF1d", false, "eab20e4f159b48cfbc01b1885804e24f681f80e7a64f909182763a4e3361bee8"),
        Spec("phonon-es-noa", "Noa", "es", "b6FvJAiokjdqIti4", true, "0bc37938a306a35f6c9f8ea53ccca14c5fc8b5575850f0cd15b352f4c3ce826e"),
        Spec("phonon-es-lucia-sol", "Lucía-Sol", "es", "3p0eIGbkmny71GlA", true, "275928c11b3c8b02e51c72653d060433e1d73a01458ef21b18e9a7f5cbd5205c"),
        Spec("phonon-es-candela", "Candela", "es", "c9wqBDmQiBie5q6Y", true, "4857d013c7502e4d074778b17122e85919bffa52741a0072e412dd3926853dcb"),
        Spec("phonon-es-celia", "Celia", "es", "rmLBOdHrfkFym9MM", true, "6ed37f47fe59674b0c9f2c099ab983d4a847ca14d09aedf80f1608a11148c757"),
        Spec("phonon-es-alba", "Alba", "es", "u2UscyAnHilpiwmf", true, "edd14cc89944ec7a9b1a87cc6be6f371f1a56791d344d921f850e2106e6dee9e"),
        Spec("phonon-es-alicia", "Alicia", "es", "4701YgRXjkBcg6sL", true, "74c6bf732b76478e77072d21feca13b0bf0c664eccd2186902a63ba0d9effe59"),
        Spec("phonon-es-marcos", "Marcos", "es", "jvPx8j8zLGQ3utZz", false, "be8c5f329070f40c39007bea13cee9503fe71599704cfe55c67d6eb51f5e6eb2"),
        Spec("phonon-es-borja", "Borja", "es", "tIjCgP8v3RY8UpgM", false, "fc8828dcdad4a09b7066b9008b108b77976ec4880d531da7761ded9a431bd208"),
        Spec("phonon-es-iker", "Iker", "es", "t-_TS1e-0GzDAX02", false, "25c6df91a261bcb96d9e5152c9b0988398859c0e6f4ee5f08dd577fd3bd0300d"),
        Spec("phonon-es-nuno", "Nuno", "es", "fghJGlv90qu8OJ36", false, "60656e9cd518454850a7e6ecacb953572a4a23f0a358fe3b4fb946b67f6bf934"),
        Spec("phonon-es-izan", "Izan", "es", "Ejb29qHnSOK0cIHY", false, "471332253b2f76c406e395230453a7a737708cca18461237cfce0239430cb071"),
        Spec("phonon-es-guillermo", "Guillermo", "es", "FaLVVqpFQcDOtq45", false, "31a3837cc6705f37f95c27282ebeba71609b32204622245a6436258cd3d3497d"),
        Spec("phonon-es-nerea", "Nerea", "es", "EQcQFGkYfMn5YJgx", true, "c419a49606182c98e06c369d0cfb9b66cc0f16bfdbc70490fa7daf2289144986"),
    )

    /** Nomes próprios das 12 vozes do pacote só-PT, distintos dos nomes do multilíngue. */
    private val nomesPacotePt: List<String> = listOf(
        "Beatriz", "Camila", "Helena", "Larissa", "Mariana", "Natália",
        "Bruno", "Caio", "Eduardo", "Felipe", "Gustavo", "Lucas",
    )

    /** As 12 vozes pt-BR do multilíngue, com os mesmos hashes e sha256, no pacote só em português. */
    private val portugues: List<Spec> = multilingue.filter { it.idioma == "pt" }.mapIndexed { i, spec ->
        spec.copy(
            voiceId = PREFIXO_PT + spec.voiceId.removePrefix(PREFIXO_PT_BR),
            nome = nomesPacotePt[i],
            pacoteId = PACOTE_PT,
        )
    }

    /** Todas as vozes: as 37 do multilíngue e as 12 do pacote em português, nessa ordem. */
    val todas: List<Spec> = multilingue + portugues

    private val modeloMultilingue: List<Arquivo> = listOf(
        Arquivo("config.json", "$URL_MODELO/config.json", bytes = 4674L, "e312ab694d5ec1f79ccea520a2eeec989969ce07e9b4189ae7e9ad8e035ef82e"),
        Arquivo("tokenizer.json", "$URL_MODELO/tokenizer.json", bytes = 277749L, "a5e8c6060bf927ed367314f21355148fdf4acff6fadb94e49c86bc7182449433"),
        Arquivo(
            "model.q8.gguf", "$URL_MODELO/model.q8.gguf", bytes = 74553568L,
            "96fa067813244e0c6c5997b98ec2596b65ec8574b14916b48e97db056ff97e27",
        ),
        Arquivo(
            "default-voice.safetensors", "$URL_MODELO/default-voice.safetensors", BYTES_VOZ,
            "dc537478eaadc1a5257fcda2e3501ab81e14c111a5d95a5838f350db2afd0f1a",
        ),
    )

    private val modeloPt: List<Arquivo> = listOf(
        Arquivo("config.json", "$URL_MODELO_PT/config.json", bytes = 4634L, "010ea22cfd3857492587e8e73d4f94d01b410b6d3ce4b3245751086d527bb287"),
        Arquivo("tokenizer.json", "$URL_MODELO_PT/tokenizer.json", bytes = 279034L, "3621ef39ec37357fbcf6b90cc138332917a05680c51a464a59e17570618cb306"),
        Arquivo(
            "model.q8.gguf", "$URL_MODELO_PT/model.q8.gguf", bytes = 74553568L,
            "e1ab3d6a1a6835ab73ac1fc1b326c9a8238292c101d2050296413ab30dba7681",
        ),
        Arquivo(
            "default-voice.safetensors", "$URL_MODELO_PT/default-voice.safetensors", BYTES_VOZ,
            "842930df459e1d636cdd3414cd60ab2631ebfdff29460a922415e506b1cc5ed1",
        ),
    )

    /** Arquivos do modelo de cada pacote (sem as vozes). */
    private val modelos: Map<String, List<Arquivo>> = mapOf(PACOTE_ID to modeloMultilingue, PACOTE_PT to modeloPt)

    /** Pasta de cada pacote, dentro de filesDir. */
    private val pastas: Map<String, String> = mapOf(PACOTE_ID to "phonon/40m", PACOTE_PT to "phonon/40m-pt")

    private fun arquivoDaVoz(spec: Spec): Arquivo =
        Arquivo("voices/${spec.hashId}.safetensors", "$URL_VOZES/${spec.hashId}.safetensors", spec.bytes, spec.sha256)

    /** Arquivos do pacote: o modelo dele e o arquivo de cada voz que ele traz. */
    fun arquivos(pacoteId: String): List<Arquivo> =
        modelos.getValue(pacoteId) + doPacote(pacoteId).map { arquivoDaVoz(it) }

    fun bytesDoPacote(pacoteId: String): Long = arquivos(pacoteId).sumOf { it.bytes }

    /** Pasta do pacote relativa a filesDir: "phonon/40m" ou "phonon/40m-pt". */
    fun pastaLocal(pacoteId: String): String = pastas.getValue(pacoteId)

    /** Revisão do cache de áudio da voz: o pacote em português tem a sua. */
    fun revisaoCache(voiceId: String): String =
        if (ehPacotePt(voiceId)) REVISAO_CACHE_PT else REVISAO_CACHE

    fun doPacote(pacoteId: String): List<Spec> = todas.filter { it.pacoteId == pacoteId }

    fun ehPhonon(voiceId: String): Boolean = voiceId.startsWith(PREFIXO)

    /** Verdadeiro para as vozes do pacote só em português (rótulo "Phonon PT" na UI). */
    fun ehPacotePt(voiceId: String): Boolean = spec(voiceId)?.pacoteId == PACOTE_PT

    fun spec(voiceId: String): Spec? = todas.firstOrNull { it.voiceId == voiceId }

    /** Arquivos que a voz precisa para falar: o modelo do pacote dela e o arquivo da voz. */
    fun arquivosDaVoz(spec: Spec): List<Arquivo> = modelos.getValue(spec.pacoteId) + arquivoDaVoz(spec)
}
