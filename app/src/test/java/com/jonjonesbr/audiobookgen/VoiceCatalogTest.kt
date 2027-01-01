package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.VoiceOption
import com.jonjonesbr.audiobookgen.util.PacoteVozes
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCatalogTest {

    @Test fun agrupaIdiomaExatoEDeixaVariantesComoAlternativas() {
        val ptBr = VoiceOption("pt-br", "Brasileira", "pt-BR", false, "edge")
        val ptPt = VoiceOption("pt-pt", "Portuguesa", "pt-PT", false, "edge")
        val english = VoiceOption("en", "English", "en-US", false, "edge")
        val multilingual = VoiceOption("multi", "Multilíngue", "multilingual", false, "gemini")

        val groups = VoiceCatalog.agruparPorIdiomaPreferido(
            listOf(ptBr, ptPt, english, multilingual),
            "pt-BR"
        )

        assertEquals("pt-BR", groups.idiomaPreferido)
        assertEquals(listOf(ptBr), groups.recomendadas)
        assertEquals(listOf(ptPt, english, multilingual), groups.outras)
    }

    @Test fun portuguesSemRegiaoPriorizaPtBrSemPromoverPtPtOuPortuguesGenerico() {
        val ptBr = VoiceOption("pt-br", "Brasileira", "pt-BR", false, "edge")
        val ptPt = VoiceOption("pt-pt", "Portuguesa", "pt-PT", false, "edge")
        val genericPt = VoiceOption("pt", "Português", "pt", false, "kokoro")

        val groups = VoiceCatalog.agruparPorIdiomaPreferido(listOf(ptBr, ptPt, genericPt), "pt")

        assertEquals("pt-BR", groups.idiomaPreferido)
        assertEquals(listOf(ptBr), groups.recomendadas)
        assertEquals(listOf(ptPt, genericPt), groups.outras)
    }

    @Test fun idiomaSemRegiaoRecomendaVariantesDoMesmoIdioma() {
        val voices = listOf(
            VoiceOption("es-es", "Espanhol europeu", "es-ES", false, "edge"),
            VoiceOption("es-mx", "Espanhol mexicano", "es-MX", false, "edge"),
            VoiceOption("en-us", "Inglês", "en-US", false, "edge")
        )

        val groups = VoiceCatalog.agruparPorIdiomaPreferido(voices, "es")

        assertEquals(listOf("es-es", "es-mx"), groups.recomendadas.map { it.id })
        assertEquals(listOf("en-us"), groups.outras.map { it.id })
    }

    @Test fun vozGenericaDoSistemaPermaneceNasAlternativas() {
        val genericVoice = VoiceOption(
            "android-generic", "Voz do sistema", "pt-BR", false, "android", isGenerico = true
        )
        val specificVoice = VoiceOption("pt-br", "Brasileira", "pt-BR", false, "android")

        val groups = VoiceCatalog.agruparPorIdiomaPreferido(
            listOf(genericVoice, specificVoice),
            "pt-BR"
        )

        assertEquals(listOf(specificVoice), groups.recomendadas)
        assertEquals(listOf(genericVoice), groups.outras)
    }

    @Test fun catalogoIncluiTodosOsModelosPiperPtBrComPacotesSeparados() {
        val packages = VoiceCatalog.pacotesRegistrados().filter { it.id.startsWith("piper-ptbr-") }
        assertEquals(
            listOf(
                "piper-ptbr-cadu", "piper-ptbr-dii", "piper-ptbr-edresson", "piper-ptbr-faber",
                "piper-ptbr-jeff", "piper-ptbr-miro", "piper-ptbr-razo", "piper-ptbr-helena"
            ),
            packages.map { it.id }
        )
        assertEquals(8, packages.flatMap { it.vozes }.count { it.language == "pt-BR" })
        assertTrue(packages.all { it.engine == "kokoro" && it.download != null })
        assertTrue(packages.all { it.vozes.single().id == "${it.id}::main-pt" })
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("piper-ptbr-cadu::main-pt", "edge"))
        assertEquals("piper-ptbr-dii", VoiceCatalog.modelRootId("piper-ptbr-dii::main-pt"))
        assertTrue(packages.first { it.id == "piper-ptbr-dii" }.vozes.single().description.contains("CC BY-NC-SA 4.0"))
        assertTrue(packages.first { it.id == "piper-ptbr-miro" }.vozes.single().description.contains("CC BY-NC-SA 4.0"))
    }

    @Test fun catalogoPiperIncluiDuasVozesEnUsEUmaEsMxSobDemanda() {
        val packages = VoiceCatalog.pacotesRegistrados().filter { it.id.startsWith("piper-enus-") || it.id == "piper-esmx-claude-high" }

        assertEquals(
            listOf("piper-enus-ljspeech-medium", "piper-enus-norman-medium", "piper-esmx-claude-high"),
            packages.map { it.id }
        )
        assertTrue(packages.all { it.engine == "kokoro" && it.download != null && it.tamanhoDownloadMb == 68 })
        assertEquals(listOf("en-US", "en-US", "es-MX"), packages.map { it.vozes.single().language })
        assertEquals(
            listOf("piper-enus-ljspeech-medium::main", "piper-enus-norman-medium::main", "piper-esmx-claude-high::main"),
            packages.map { it.vozes.single().id }
        )
        assertTrue(packages.all { it.vozes.single().description.contains("Model repository MIT") })
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("piper-enus-ljspeech-medium::main", "edge"))
        assertEquals("piper-esmx-claude-high", VoiceCatalog.modelRootId("piper-esmx-claude-high::main"))
    }

    @Test fun piperDeOutrosIdiomasFicaEmAlternativasParaUsuarioPtBr() {
        val voices = VoiceCatalog.pacotesRegistrados()
            .filter { it.id.startsWith("piper-") }
            .flatMap { it.vozes }
        val groups = VoiceCatalog.agruparPorIdiomaPreferido(voices, "pt-BR")

        assertEquals(8, groups.recomendadas.size)
        assertEquals(listOf("en-US", "en-US", "es-MX"), groups.outras.map { it.language })
    }

    @Test fun pocketOfereceVozesOfflineParaPtBrInglesEEspanhol() {
        val voices = VoiceCatalog.forEngine("pocket")

        assertEquals(
            listOf("pocket-ptbr-rafael", "pocket-en-alba", "pocket-es-lola"),
            voices.map { it.id }
        )
        assertEquals(listOf("pt-BR", "en-US", "es-ES"), voices.map { it.language })
        assertTrue(voices.all { it.engine == "pocket" })
        assertEquals("pocket", VoiceCatalog.effectiveEngine("pocket-ptbr-rafael", "edge"))
        assertEquals("pocket-ptbr-int8", VoiceCatalog.modelRootId("pocket-ptbr-rafael"))
    }

    @Test fun pocketPriorizaSomenteIdiomaDoUsuarioEDeixaOutrosComoAlternativas() {
        val voices = VoiceCatalog.forEngine("pocket")

        val pt = VoiceCatalog.agruparPorIdiomaPreferido(voices, "pt-BR")
        assertEquals(listOf("pocket-ptbr-rafael"), pt.recomendadas.map { it.id })
        assertEquals(listOf("pocket-en-alba", "pocket-es-lola"), pt.outras.map { it.id })

        val en = VoiceCatalog.agruparPorIdiomaPreferido(voices, "en-US")
        assertEquals(listOf("pocket-en-alba"), en.recomendadas.map { it.id })
        assertEquals(listOf("pocket-ptbr-rafael", "pocket-es-lola"), en.outras.map { it.id })

        val es = VoiceCatalog.agruparPorIdiomaPreferido(voices, "es")
        assertEquals(listOf("pocket-es-lola"), es.recomendadas.map { it.id })
        assertEquals(listOf("pocket-ptbr-rafael", "pocket-en-alba"), es.outras.map { it.id })
    }

    @Test fun seletorPrincipalIncluiVozesPocketComTodosOsIdiomas() {
        val voices = VoiceCatalog.forVoiceSelection()
        val pocket = voices.filter { it.engine == "pocket" }

        assertEquals(
            listOf("pocket-ptbr-rafael", "pocket-en-alba", "pocket-es-lola"),
            pocket.map { it.id }
        )
        val pt = VoiceCatalog.agruparPorIdiomaPreferido(voices, "pt-BR")
        assertTrue(pt.recomendadas.any { it.id == "pocket-ptbr-rafael" })
        assertTrue(pt.outras.any { it.id == "pocket-en-alba" })
        assertTrue(pt.outras.any { it.id == "pocket-es-lola" })
    }

    @Test fun phononEhPrimeiroNaSelecaoENosPacotesRegistrados() {
        assertEquals("phonon", VoiceCatalog.forVoiceSelection().first().engine)
        assertEquals("phonon-40m", VoiceCatalog.pacotesRegistrados().first().id)
    }

    @Test fun vozesMossEmPortuguesDoBrasilCompartilhamSeusPacotes() {
        val vozes = VoiceCatalog.forVoiceSelection().filter { it.engine == "moss" }
        assertEquals(
            listOf("moss-ptbr-1", "moss-ptbr-2", "moss-ptbr-3", "moss-ptbr-4", "moss-ptbr-iasmin"),
            vozes.map { it.id },
        )
        assertTrue(vozes.all { it.language == "pt-BR" })
        val quatroVozes = vozes.filter { it.id != "moss-ptbr-iasmin" }
        assertTrue(quatroVozes.all { VoiceCatalog.modelRootId(it.id) == "moss-ptbr" })
        assertEquals("moss-ptbr-iasmin", VoiceCatalog.modelRootId("moss-ptbr-iasmin"))
    }

    @Test fun zonosTemVinteEDuasVozesNoMotorZonosNumPacoteProprio() {
        val vozes = VoiceCatalog.forEngine("zonos")
        assertEquals(22, vozes.size)
        assertTrue(vozes.all { it.id.startsWith("zonos3-") && it.engine == "zonos" })
        assertTrue(vozes.all { it.description.startsWith("ZONOS3-Mini · ") })
        assertEquals(vozes.map { it.id }.distinct().size, vozes.size)
        assertTrue(vozes.all { VoiceCatalog.pacoteDaVoz(it.id)?.id == "zonos3-mini" })
        assertEquals("zonos3-mini", VoiceCatalog.modelRootId("zonos3-pt-leonor"))
    }

    @Test fun zonosEhResolvidoPeloPrefixoEFicaNaSelecao() {
        assertEquals("zonos", VoiceCatalog.effectiveEngine("zonos3-en-jett", "edge"))
        assertTrue(VoiceCatalog.forVoiceSelection().any { it.id == "zonos3-pt-leonor" })
        assertEquals("zonos", VoiceCatalog.forVoiceSelection().first { it.id == "zonos3-pt-leonor" }.engine)
    }

    @Test fun zonosUsaClipeEmbarcadoEnquantoOPacoteNaoEstaBaixado() {
        assertEquals("zonos-preview-pt-leonor.mp3", VoiceCatalog.previewAssetName("zonos3-pt-leonor"))
        assertEquals("zonos-preview-en-cillian.mp3", VoiceCatalog.previewAssetName("zonos3-en-cillian"))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("zonos3-pt-leonor", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("zonos3-pt-leonor", pacotePronto = true))
    }

    @Test fun pacoteIncompativelSomeMesmoSemSerOculto() {
        // Compatível e pacote comum: visível sem consultar a instalação.
        assertTrue(VoiceCatalog.visivelNoCatalogo(compativel = true, ocultoSemInstalacao = false) { false })
        // Incompatível: escondido, mesmo instalado e mesmo sem ser oculto.
        assertFalse(VoiceCatalog.visivelNoCatalogo(compativel = false, ocultoSemInstalacao = false) { true })
        // Incompatível não consulta a instalação.
        var consultou = false
        VoiceCatalog.visivelNoCatalogo(compativel = false, ocultoSemInstalacao = true) {
            consultou = true
            true
        }
        assertFalse(consultou)
    }

    @Test fun generoDesconhecidoMostraSomenteIdioma() {
        val voice = VoiceOption("piper", "Voz", "pt-BR", false, "kokoro", generoConhecido = false)
        assertEquals("pt-BR", voice.metaLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun vozNormal() {
        val voice = VoiceOption("test-id", "João", "pt-BR", true, "edge")
        assertEquals("João · pt-BR · masculina", voice.displayLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun vozMultilingue() {
        val voice = VoiceOption("test-id", "Ava", "multilingual", false, "edge")
        assertEquals("Ava · multilíngue · feminina", voice.displayLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun vozGenerica() {
        val voice = VoiceOption("test-id", "Voz do Sistema", "pt-BR", false, "android", isGenerico = true)
        assertEquals("Voz do Sistema", voice.displayLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun vozFeminina() {
        val voice = VoiceOption("test-id", "Maria", "es-ES", false, "edge")
        assertEquals("Maria · es-ES · feminina", voice.displayLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun metaLabelSemNome() {
        val voice = VoiceOption("test-id", "João", "pt-BR", true, "edge")
        assertEquals("pt-BR · masculina", voice.metaLabel("multilíngue", "masculina", "feminina"))
    }

    @Test fun forEngineEdge() {
        val voices = VoiceCatalog.forEngine("edge")
        assertEquals(14, voices.size)
        assertEquals("edge", voices.first().engine)
    }

    @Test fun forEngineGemini() {
        val voices = VoiceCatalog.forEngine("gemini")
        assertEquals(29, voices.size)
        assertEquals("gemini", voices.first().engine)
    }

    @Test fun forEngineOnnxIncludesSupertonic() {
        val voices = VoiceCatalog.forEngine("onnx")
        assertEquals(24, voices.size) // 12 Supertonic V2 + 12 Supertonic V3
        assertEquals(24, voices.count { it.id.startsWith("supertonic-") })
    }

    @Test fun effectiveEngineOnnx() {
        assertEquals("onnx", VoiceCatalog.effectiveEngine("supertonic-f1", "edge"))
    }

    @Test fun effectiveEngineAndroid() {
        assertEquals("android", VoiceCatalog.effectiveEngine("android::com.google.android.tts::pt-BR-1", "edge"))
    }

    @Test fun effectiveEngineFallback() {
        assertEquals("edge", VoiceCatalog.effectiveEngine("pt-BR-ThalitaMultilingualNeural", "edge"))
    }

    @Test fun forEngineElevenLabs() {
        val voices = VoiceCatalog.forEngine("elevenlabs")
        assertEquals(10, voices.size)
        assertEquals(10, voices.count { it.engine == "elevenlabs" })
    }

    @Test fun findAnyElevenLabsRachel() {
        val voice = VoiceCatalog.findAny("elevenlabs-21m00Tcm4TlvDq8ikWAM")
        assertEquals("Rachel", voice?.name)
    }

    @Test fun effectiveEngineElevenLabs() {
        assertEquals("elevenlabs", VoiceCatalog.effectiveEngine("elevenlabs-algumid", "edge"))
    }

    @Test fun forEngineKokoro() {
        val voices = VoiceCatalog.forEngine("kokoro")
        // Paradee (7), 4 Tiny-Voca, 30 KittenTTS 2 (Pico e Nano), MMS e dez pacotes Piper.
        assertEquals(53, voices.size)
        assertEquals(53, voices.count { it.engine == "kokoro" })
        // Vozes pt-BR: Paradee (2), Tiny-Voca (4), KittenTTS 2 (8), MMS (1) e Piper (7).
        assertEquals(23, voices.count { it.language == "pt-BR" })
        assertTrue(voices.any { it.id == "kokoro-em-alex" && it.language == "es-ES" })
        // O catálogo bruto ainda traz a voz MMS; quem a esconde sem instalação é a regra abaixo.
        assertTrue(voices.any { it.id == "mms-por::main-pt" })
    }

    @Test fun mmsEhPacoteOcultoSemInstalacaoENaoOsOutrosPacotes() {
        val mms = VoiceCatalog.pacotesRegistrados().first { it.id == "mms-por" }
        assertTrue(mms.ocultoSemInstalacao)
        val outros = VoiceCatalog.pacotesRegistrados().filter { it.id != "mms-por" }
        assertTrue(outros.none { it.ocultoSemInstalacao })
    }

    @Test fun visivelParaDownloadEscondePacoteOcultoSemInstalacao() {
        // Oculto e não instalado: some do catálogo.
        assertFalse(VoiceCatalog.visivelParaDownload(ocultoSemInstalacao = true) { false })
        // Oculto mas já instalado: continua visível (usar e apagar).
        assertTrue(VoiceCatalog.visivelParaDownload(ocultoSemInstalacao = true) { true })
        // Pacote comum: sempre visível.
        assertTrue(VoiceCatalog.visivelParaDownload(ocultoSemInstalacao = false) { false })
    }

    @Test fun visivelParaDownloadNaoConsultaInstalacaoDePacoteComum() {
        var consultou = false
        VoiceCatalog.visivelParaDownload(ocultoSemInstalacao = false) {
            consultou = true
            false
        }
        assertFalse(consultou)
    }

    @Test fun catalogoKokoroIncluiAsQuatroVozesInglesasDoParadee() {
        val voices = VoiceCatalog.forEngine("kokoro").filter { it.id.startsWith("kokoro-en-") }
        val params = voices.mapNotNull {
            com.jonjonesbr.audiobookgen.tts.kokoroVoiceParams(it.id)
        }

        assertEquals(4, voices.size)
        assertEquals(4, params.size)
        assertEquals(listOf(3, 22, 18, 25), params.map { it.sid })
        assertTrue(voices.all { it.language == "en-US" || it.language == "en-GB" })
        assertEquals(2, voices.count { it.language == "en-US" })
        assertEquals(2, voices.count { it.language == "en-GB" })
        assertTrue(params.all { it.lang == null })

        val groups = VoiceCatalog.agruparPorIdiomaPreferido(voices, "en-US")
        assertEquals(2, groups.recomendadas.size)
        assertEquals(2, groups.outras.size)
    }

    @Test fun findAnyKokoro() {
        assertEquals("Dora", VoiceCatalog.findAny("kokoro-pf-dora")?.name)
        assertEquals("Alex", VoiceCatalog.findAny("kokoro-pm-alex")?.name)
        assertNull(VoiceCatalog.findAny("kokoro-pm-santa"))
    }

    @Test fun effectiveEngineKokoro() {
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("kokoro-pf-dora", "edge"))
    }

    @Test fun modelRootIdKokoroCompartilhaBundle() {
        assertEquals("paradee-ptbr", VoiceCatalog.modelRootId("kokoro-pf-dora"))
        assertEquals("paradee-ptbr", VoiceCatalog.modelRootId("kokoro-pm-santa"))
        assertEquals("paradee-v13", VoiceCatalog.modelRootId("kokoro-en-af-heart"))
        assertEquals("paradee-v13", VoiceCatalog.modelRootId("kokoro-en-af-alloy"))
    }

    @Test fun previewClipUrlKokoroApontaParaClipHospedado() {
        assertEquals(
            "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/kokoro-preview-pf-dora.mp3",
            VoiceCatalog.previewClipUrl("kokoro-pf-dora")
        )
        assertEquals(
            "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/kokoro-preview-en-af-heart.mp3",
            VoiceCatalog.previewClipUrl("kokoro-en-af-heart")
        )
        assertNull(VoiceCatalog.previewClipUrl("kokoro-pm-santa"))
        assertEquals(null, VoiceCatalog.previewClipUrl("pt-BR-ThalitaMultilingualNeural"))
    }

    @Test fun previewClipUrlSupertonicApontaParaClipPorEstiloEIdioma() {
        val base = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/"
        // Multilíngue (sem sufixo) e variante PT da mesma voz apontam para o mesmo clipe.
        assertEquals(base + "supertonic-preview-f1-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-f1"))
        assertEquals(base + "supertonic-preview-f1-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-f1-pt"))
        assertEquals(base + "supertonic-preview-m3-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-m3-pt"))
        assertEquals(base + "supertonic-preview-m5-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-m5-pt"))
        // Ids fora do padrão não têm clipe.
        assertEquals(null, VoiceCatalog.previewClipUrl("supertonic-f6-pt"))
        assertEquals(null, VoiceCatalog.previewClipUrl("supertonic-x1"))
    }

    @Test fun previewClipUrlSupertonicMultilinguePorIdioma() {
        val base = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/"
        assertEquals(base + "supertonic-preview-f1-es.mp3", VoiceCatalog.previewClipUrl("supertonic-f1", "es"))
        assertEquals(base + "supertonic-preview-m1-en.mp3", VoiceCatalog.previewClipUrl("supertonic-m1", "en"))
        // Tag de locale é reduzida ao código; idioma sem clipe cai em pt.
        assertEquals(base + "supertonic-preview-f1-es.mp3", VoiceCatalog.previewClipUrl("supertonic-f1", "es-ES"))
        assertEquals(base + "supertonic-preview-f1-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-f1", "fr"))
    }

    @Test fun previewClipUrlSupertonicPtIgnoraIdiomaPedido() {
        val base = "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/"
        // Estilos -pt têm só o clipe pt, mesmo quando o aparelho pede en.
        assertEquals(base + "supertonic-preview-f2-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-f2-pt", "en"))
        assertEquals(base + "supertonic-preview-m1-pt.mp3", VoiceCatalog.previewClipUrl("supertonic-m1-pt", "es"))
    }

    @Test fun idiomaPreviaSupertonicSoVariaNosMultilingues() {
        assertEquals("es", VoiceCatalog.idiomaPreviaSupertonic("supertonic-m1", "es"))
        assertEquals("pt", VoiceCatalog.idiomaPreviaSupertonic("supertonic-f1", "de"))
        assertEquals("pt", VoiceCatalog.idiomaPreviaSupertonic("supertonic-f3", "en"))
        assertEquals("pt", VoiceCatalog.idiomaPreviaSupertonic("supertonic-f1-pt", "en"))
    }

    @Test fun clipesSupertonicEsperadosSaoQuatorzeArquivos() {
        // Lista de arquivos a publicar no repo HF: 10 estilos em pt (F1..F5, M1..M5) mais
        // f1/m1 em es e en. f1-pt e m1-pt são o mesmo arquivo do clipe pt multilíngue.
        val esperados = (listOf("f", "m").flatMap { g -> (1..5).map { "$g$it" } })
            .map { "supertonic-preview-$it-pt.mp3" } +
            listOf("f1", "m1").flatMap { e -> listOf("es", "en").map { "supertonic-preview-$e-$it.mp3" } }
        val gerados = VoiceCatalog.forEngine("onnx")
            .filterNot { it.id.startsWith("supertonic-v3-") }
            .flatMap { voz -> listOf("pt", "es", "en").map { VoiceCatalog.previewClipUrl(voz.id, it)!!.substringAfterLast('/') } }
            .distinct()
            .sorted()
        assertEquals(14, gerados.size)
        assertEquals(esperados.sorted(), gerados)
    }

    @Test fun vozesPiperUsamMotorKokoroMasNaoTemClipePreRenderizado() {
        // A amostra do motor "kokoro" só baixa clipe hospedado; sem clipe (Piper), o preview
        // precisa sintetizar localmente (AudiobookViewModel.gerarAmostra).
        val vozes = VoiceCatalog.pacotesRegistrados().filter { it.id.startsWith("piper-") }.flatMap { it.vozes }
        assertEquals(11, vozes.size)
        for (voz in vozes) {
            assertEquals("kokoro", VoiceCatalog.effectiveEngine(voz.id, "edge"))
            assertEquals(null, VoiceCatalog.previewClipUrl(voz.id))
        }
    }

    @Test fun previewClipUrlMmsApontaParaClipHospedado() {
        assertEquals(
            "https://huggingface.co/JonJonesBR/lylyreader-tts-models/resolve/main/mms-preview-main-pt.mp3",
            VoiceCatalog.previewClipUrl("mms-por::main-pt")
        )
    }

    @Test fun previewAssetNameSupertonicMultilinguePorIdioma() {
        assertEquals("supertonic-preview-f1-pt.mp3", VoiceCatalog.previewAssetName("supertonic-f1", "pt"))
        assertEquals("supertonic-preview-f1-es.mp3", VoiceCatalog.previewAssetName("supertonic-f1", "es"))
        assertEquals("supertonic-preview-m1-en.mp3", VoiceCatalog.previewAssetName("supertonic-m1", "en"))
        // Tag de locale é reduzida ao código; idioma sem clipe cai em pt.
        assertEquals("supertonic-preview-m1-es.mp3", VoiceCatalog.previewAssetName("supertonic-m1", "es-ES"))
        assertEquals("supertonic-preview-f1-pt.mp3", VoiceCatalog.previewAssetName("supertonic-f1", "fr"))
    }

    @Test fun previewAssetNameSupertonicPtIgnoraIdiomaPedido() {
        assertEquals("supertonic-preview-f2-pt.mp3", VoiceCatalog.previewAssetName("supertonic-f2-pt", "en"))
        assertEquals("supertonic-preview-m1-pt.mp3", VoiceCatalog.previewAssetName("supertonic-m1-pt", "es"))
        assertEquals("supertonic-preview-m3-pt.mp3", VoiceCatalog.previewAssetName("supertonic-m3"))
    }

    @Test fun previewAssetNameNuloParaSupertonicForaDoPadrao() {
        // Kokoro e MMS agora têm nome de clipe (ver previewAssetNameDaFamiliaKokoroMmsEPiper).
        assertEquals(null, VoiceCatalog.previewAssetName("supertonic-f6-pt", "pt"))
        assertEquals(null, VoiceCatalog.previewAssetName("supertonic-x1", "pt"))
    }

    @Test fun catalogoKokoroSincronizadoComEngine() {
        // Guard anti-dessincronização: toda voz "kokoro-*" do catálogo precisa ter sid no
        // engine (kokoroVoiceParams). PT-BR exige lang explícito; inglês usa o lexicon padrão.
        // Vozes de pacote local no formato "<packId>::<vozId>" (BYOM/Parte A, ex.: MMS-TTS)
        // resolvem por um caminho DIFERENTE (BYOMManager.resolver, não kokoroVoiceParams) —
        // testado à parte em BYOMManagerTest, fora do escopo deste guard.
        for (voice in VoiceCatalog.forEngine("kokoro").filter { it.id.startsWith("kokoro-") }) {
            val params = com.jonjonesbr.audiobookgen.tts.kokoroVoiceParams(voice.id)
            assertTrue("voz sem mapeamento no engine: ${voice.id}", params != null)
            val expectedLang = when {
                voice.language == "pt-BR" -> "pt-BR"
                voice.language.startsWith("es") -> "es"
                else -> null
            }
            assertEquals("lang incorreto no engine: ${voice.id}", expectedLang, params?.lang)
        }
    }

    // ── Modelo de pacotes (V6 T2.1 — RN-3: 1 download habilita N vozes) ────────────────

    @Test fun pacoteParadeeHabilitaDoraEAlexEV13SemPacoteKokoroAntigo() {
        val dora = VoiceCatalog.pacoteDaVoz("kokoro-pf-dora")
        val alex = VoiceCatalog.pacoteDaVoz("kokoro-pm-alex")
        val heart = VoiceCatalog.pacoteDaVoz("kokoro-en-af-heart")
        val emAlex = VoiceCatalog.pacoteDaVoz("kokoro-em-alex")
        val santa = VoiceCatalog.pacoteDaVoz("kokoro-pm-santa")
        // Dora e Alex compartilham o pacote paradee-ptbr (17 MB); as 5 v1.3 compartilham paradee-v13 (9 MB);
        // o pacote antigo "kokoro" (350 MB) foi removido.
        assertEquals("paradee-ptbr", dora?.id)
        assertEquals(dora, alex)
        assertEquals(listOf("kokoro-pf-dora", "kokoro-pm-alex"), dora?.vozes?.map { it.id })
        assertEquals(17, dora?.tamanhoDownloadMb)
        assertEquals("paradee-v13", heart?.id)
        assertEquals(heart, emAlex)
        assertEquals(
            listOf(
                "kokoro-en-af-heart",
                "kokoro-en-bf-isabella",
                "kokoro-en-am-puck",
                "kokoro-en-bm-fable",
                "kokoro-em-alex",
            ),
            heart?.vozes?.map { it.id }
        )
        assertEquals(9, heart?.tamanhoDownloadMb)
        assertNull(santa)
        assertTrue(VoiceCatalog.pacotesRegistrados().none { it.id == "kokoro" })
    }

    @Test fun pacotesTinyVocaHabilitamQuatroVozesLevesEmDoisPacotes() {
        val haple = VoiceCatalog.pacoteDaVoz("tinyvoca-haple-f")
        val semfence = VoiceCatalog.pacoteDaVoz("tinyvoca-semfence-m")
        assertEquals("tinyvoca-haple", haple?.id)
        assertEquals(listOf("tinyvoca-haple-f", "tinyvoca-haple-m"), haple?.vozes?.map { it.id })
        assertEquals("tinyvoca-semfence", semfence?.id)
        assertEquals(listOf("tinyvoca-semfence-f", "tinyvoca-semfence-m"), semfence?.vozes?.map { it.id })
        assertEquals(21, haple?.tamanhoDownloadMb)
        assertTrue(haple!!.vozes.all { it.description.contains("leve e rápida") && it.language == "pt-BR" })
        assertEquals(listOf(false, true), haple.vozes.map { it.isMale })
    }

    @Test fun vozesTinyVocaResolvemParaOMotorKokoroEPreviaEmbarcada() {
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("tinyvoca-haple-m", "edge"))
        assertEquals("tinyvoca-semfence", VoiceCatalog.modelRootId("tinyvoca-semfence-f"))
        assertEquals("tinyvoca-preview-haple-f.mp3", VoiceCatalog.previewAssetName("tinyvoca-haple-f"))
        assertEquals("tinyvoca-preview-haple-m.mp3", VoiceCatalog.previewAssetName("tinyvoca-haple-m"))
        assertEquals("tinyvoca-preview-semfence-f.mp3", VoiceCatalog.previewAssetName("tinyvoca-semfence-f"))
        assertEquals("tinyvoca-preview-semfence-m.mp3", VoiceCatalog.previewAssetName("tinyvoca-semfence-m"))
        assertEquals("kitten-preview-pico-pt-juliana.mp3", VoiceCatalog.previewAssetName("kitten-pico-pt-juliana"))
        assertEquals("kitten-preview-nano-en-eleanor.mp3", VoiceCatalog.previewAssetName("kitten-nano-en-eleanor"))
        assertEquals("kitten-preview-nano-es-mateo.mp3", VoiceCatalog.previewAssetName("kitten-nano-es-mateo"))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("kitten-pico-pt-juliana", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("kitten-pico-pt-juliana", pacotePronto = true))
        assertNull(VoiceCatalog.previewClipUrl("tinyvoca-haple-f"))
        assertNull(VoiceCatalog.previewClipUrl("tinyvoca-semfence-m"))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("tinyvoca-haple-f", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("tinyvoca-haple-f", pacotePronto = true))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("tinyvoca-semfence-m", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("tinyvoca-semfence-m", pacotePronto = true))
    }

    @Test fun pacotesKittenTts2HabilitamTrintaVozesNoMotorKokoro() {
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("kitten-pico-pt-juliana", "edge"))
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("kitten-nano-en-eleanor", "edge"))
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("kitten-nano-es-sofia", "edge"))
        assertEquals("kitten-pico-pt", VoiceCatalog.modelRootId("kitten-pico-pt-juliana"))
        assertEquals("kitten-nano-en", VoiceCatalog.modelRootId("kitten-nano-en-eleanor"))
        val nanoEn = VoiceCatalog.pacoteDaVoz("kitten-nano-en-eleanor")!!
        assertEquals(10, nanoEn.vozes.size)
        assertEquals(listOf("en-US"), nanoEn.idiomas)
        assertNull(VoiceCatalog.pacoteDaVoz("kitten-mini-pt-beatriz"))
    }

    @Test fun todasAsVozesDoCatalogoTemNomeDePessoaSemSufixoTecnico() {
        assertEquals("Clara", VoiceCatalog.findAny("supertonic-f1")?.name)
        assertEquals("Lucas", VoiceCatalog.findAny("supertonic-m1-pt")?.name)
        assertEquals("Lívia", VoiceCatalog.findAny("tinyvoca-haple-f")?.name)
        assertEquals("Bruno", VoiceCatalog.findAny("tinyvoca-semfence-m")?.name)
        assertEquals("Juliana", VoiceCatalog.findAny("kitten-pico-pt-juliana")?.name)
        assertEquals("Vera", VoiceCatalog.findAny("mms-por::main-pt")?.name)
        assertEquals("Laura", VoiceCatalog.findAny("piper-enus-ljspeech-medium::main")?.name)
    }

    @Test fun pacoteParadeeFicaAntesDoKokoroEDefaultSegueDora() {
        assertEquals("kokoro-pf-dora", VoiceCatalog.defaultFor("kokoro").id)
        assertEquals("paradee-ptbr", VoiceCatalog.pacotesDoEngine("kokoro").first().id)
    }

    @Test fun pacoteSupertonicTambemEhUmDownloadParaNVozes() {
        val pacote = VoiceCatalog.pacoteDaVoz("supertonic-f1")
        assertEquals("supertonic-m1", pacote?.id)
        assertEquals("onnx", pacote?.engine)
        // 2 multilíngues + 5 F-pt + 5 M-pt = 12 vozes por 1 download.
        assertEquals(12, pacote?.vozes?.size)
        assertEquals(300, pacote?.tamanhoDownloadMb)
    }

    @Test fun pacoteSupertonicV1EhOpcionalSemVozesDuplicadas() {
        val pacote = VoiceCatalog.pacotesRegistrados().firstOrNull { it.id == "supertonic-v1" }
        assertEquals("onnx", pacote?.engine)
        assertEquals(emptyList<VoiceOption>(), pacote?.vozes)
        assertEquals(listOf("en-US"), pacote?.idiomas)
        assertEquals(255, pacote?.tamanhoDownloadMb)
        assertFalse(pacote?.ocultoSemInstalacao ?: true)
        // As F1/M1 continuam pertencendo só ao pacote V2 (sem duplicar no catálogo).
        assertEquals("supertonic-m1", VoiceCatalog.pacoteDaVoz("supertonic-f1")?.id)
        assertEquals(24, VoiceCatalog.forEngine("onnx").size)
        assertEquals(24, VoiceCatalog.forEngine("onnx").map { it.id }.toSet().size)
    }

    @Test fun pacoteSupertonicV3TemDozeVozesComNomesDistintosDoV2() {
        val pacoteV2 = VoiceCatalog.pacotesRegistrados().firstOrNull { it.id == "supertonic-m1" }!!
        val pacoteV3 = VoiceCatalog.pacotesRegistrados().firstOrNull { it.id == "supertonic-v3" }!!
        assertEquals("onnx", pacoteV3.engine)
        assertEquals(400, pacoteV3.tamanhoDownloadMb)
        assertEquals(12, pacoteV3.vozes.size)
        assertTrue(pacoteV3.vozes.all { it.id.startsWith("supertonic-v3-") })
        val nomesV2 = pacoteV2.vozes.map { it.name }.toSet()
        val nomesV3 = pacoteV3.vozes.map { it.name }.toSet()
        assertEquals(emptySet<String>(), nomesV2 intersect nomesV3)
        assertEquals("onnx", VoiceCatalog.effectiveEngine("supertonic-v3-f1", "edge"))
        assertEquals("supertonic-v3", VoiceCatalog.modelRootId("supertonic-v3-f1"))
        assertEquals("supertonic-v3-preview-f1-pt.mp3", VoiceCatalog.previewAssetName("supertonic-v3-f1"))
        assertEquals("supertonic-v3-preview-f1-es.mp3", VoiceCatalog.previewAssetName("supertonic-v3-f1", "es"))
        assertEquals("supertonic-v3-preview-m1-en.mp3", VoiceCatalog.previewAssetName("supertonic-v3-m1", "en"))
        assertEquals("supertonic-v3-preview-f2-pt.mp3", VoiceCatalog.previewAssetName("supertonic-v3-f2-pt", "en"))
        assertEquals("supertonic-v3-preview-m5-pt.mp3", VoiceCatalog.previewAssetName("supertonic-v3-m5-pt"))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("supertonic-v3-f1", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("supertonic-v3-f1", pacotePronto = true))
    }

    @Test fun vozDeNuvemNaoTemPacote() {
        assertEquals(null, VoiceCatalog.pacoteDaVoz("pt-BR-ThalitaMultilingualNeural"))
        assertEquals(null, VoiceCatalog.pacoteDaVoz("elevenlabs-21m00Tcm4TlvDq8ikWAM"))
        assertEquals(null, VoiceCatalog.pacoteDaVoz("android::pkg::voz"))
    }

    @Test fun pacotesDoEngineAgrupaPorMotor() {
        // "paradee-ptbr", "paradee-v13" e "mms-por" (Parte A) são pacotes DISTINTOS que compartilham o motor
        // "kokoro" — cada um é seu próprio download/isPronto/delete.
        assertEquals(
            listOf(
                "paradee-ptbr",
                "paradee-v13",
                "tinyvoca-haple",
                "tinyvoca-semfence",
                "kitten-pico-pt",
                "kitten-pico-en",
                "kitten-pico-es",
                "kitten-nano-pt",
                "kitten-nano-en",
                "kitten-nano-es",
                "mms-por",
                "piper-ptbr-cadu",
                "piper-ptbr-dii",
                "piper-ptbr-edresson",
                "piper-ptbr-faber",
                "piper-ptbr-jeff",
                "piper-ptbr-miro",
                "piper-ptbr-razo",
                "piper-ptbr-helena",
                "piper-enus-ljspeech-medium",
                "piper-enus-norman-medium",
                "piper-esmx-claude-high"
            ),
            VoiceCatalog.pacotesDoEngine("kokoro").map { it.id }
        )
        assertEquals(
            listOf("supertonic-m1", "supertonic-v3", "supertonic-v1"),
            VoiceCatalog.pacotesDoEngine("onnx").map { it.id }
        )
        assertEquals(emptyList<PacoteVozes>(), VoiceCatalog.pacotesDoEngine("edge"))
    }

    @Test fun registrarPacoteLocalAdicionaSemDuplicar() {
        val pacote = PacoteVozes(
            id = "teste-byom", engine = "kokoro", nomeExibicao = "BYOM teste",
            tamanhoDownloadMb = 50,
            vozes = listOf(
                VoiceOption("teste-byom-v1", "Voz BYOM", "pt-BR", false, "kokoro")
            ),
            isPronto = { true }
        )
        VoiceCatalog.registrarPacoteLocal(pacote)
        VoiceCatalog.registrarPacoteLocal(pacote) // duplicado ignora
        try {
            assertEquals("teste-byom", VoiceCatalog.pacoteDaVoz("teste-byom-v1")?.id)
            assertEquals("kokoro", VoiceCatalog.effectiveEngine("teste-byom-v1", "edge"))
            assertEquals("teste-byom", VoiceCatalog.modelRootId("teste-byom-v1"))
            // A voz do pacote BYOM aparece no catálogo do engine sem tocar na lista estática.
            assertEquals(
                "teste-byom-v1",
                VoiceCatalog.findAny("teste-byom-v1")?.id
            )
        } finally {
            // Restaura o registro (evita vazar estado entre testes).
            VoiceCatalog.removerPacoteLocal("teste-byom")
        }
        assertNull(VoiceCatalog.findAny("teste-byom-v1"))
        assertNull(VoiceCatalog.pacoteDaVoz("teste-byom-v1"))
        assertNull(VoiceCatalog.find("kokoro", "teste-byom-v1"))
    }

    @Test fun effectiveEnginePrefixoLegadoForaDoCatalogo() {
        // Equivalência estrita com o pré-T2.1: id de prefixo supertonic/kokoro que NÃO está
        // no catálogo (ex.: prefs de versão antiga com voz removida) resolve pelo prefixo.
        assertEquals("onnx", VoiceCatalog.effectiveEngine("supertonic-voz-antiga", "edge"))
        assertEquals("kokoro", VoiceCatalog.effectiveEngine("kokoro-voz-antiga", "edge"))
        assertEquals("supertonic-m1", VoiceCatalog.modelRootId("supertonic-voz-antiga"))
        assertEquals("paradee-ptbr", VoiceCatalog.modelRootId("kokoro-voz-antiga"))
    }

    @Test fun previewAssetNameDaFamiliaKokoroMmsEPiper() {
        assertEquals("kokoro-preview-pf-dora.mp3", VoiceCatalog.previewAssetName("kokoro-pf-dora"))
        assertEquals("kokoro-preview-en-af-heart.mp3", VoiceCatalog.previewAssetName("kokoro-en-af-heart"))
        assertNull(VoiceCatalog.previewAssetName("kokoro-en-af-alloy"))
        assertEquals("mms-preview-main-pt.mp3", VoiceCatalog.previewAssetName("mms-por::main-pt"))
        assertEquals("piper-preview-piper-ptbr-cadu.mp3", VoiceCatalog.previewAssetName("piper-ptbr-cadu::main-pt"))
        assertEquals(
            "piper-preview-piper-enus-ljspeech-medium.mp3",
            VoiceCatalog.previewAssetName("piper-enus-ljspeech-medium::main")
        )
    }

    @Test fun previewAssetNameNuloParaPocketNuvemEDesconhecidos() {
        assertNull(VoiceCatalog.previewAssetName("pocket-ptbr-rafael"))
        assertNull(VoiceCatalog.previewAssetName("pt-BR-AntonioNeural"))
        assertNull(VoiceCatalog.previewAssetName("piper-inexistente::main"))
    }

    @Test fun previewClipUrlRemotaSoParaKokoroMmsESupertonic() {
        assertTrue(VoiceCatalog.previewClipUrl("kokoro-en-af-heart")!!.endsWith("/kokoro-preview-en-af-heart.mp3"))
        assertNull(VoiceCatalog.previewClipUrl("kokoro-en-af-alloy"))
        assertTrue(VoiceCatalog.previewClipUrl("mms-por::main-pt")!!.endsWith("/mms-preview-main-pt.mp3"))
        assertTrue(VoiceCatalog.previewClipUrl("supertonic-f1", "es")!!.endsWith("/supertonic-preview-f1-es.mp3"))
        assertNull(VoiceCatalog.previewClipUrl("piper-ptbr-cadu::main-pt"))
        assertNull(VoiceCatalog.previewClipUrl("pocket-ptbr-rafael"))
    }

    @Test fun clipeEmbarcadoPrimeiroSupertonicSoSemPacoteBaixado() {
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("supertonic-f1", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("supertonic-f1", pacotePronto = true))
    }

    @Test fun clipeEmbarcadoPrimeiroPiperSoSemPacoteBaixado() {
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("piper-ptbr-cadu::main-pt", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("piper-ptbr-cadu::main-pt", pacotePronto = true))
    }

    @Test fun clipeEmbarcadoPrimeiroKokoroEMmsSempre() {
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("kokoro-pf-dora", pacotePronto = false))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("kokoro-pf-dora", pacotePronto = true))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("mms-por::main-pt", pacotePronto = false))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("mms-por::main-pt", pacotePronto = true))
    }

    @Test fun clipeEmbarcadoPrimeiroPocketNuncaTemAsset() {
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("pocket-ptbr-rafael", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("pocket-ptbr-rafael", pacotePronto = true))
    }

    @Test fun todaVozOfflineComClipeTemArquivoEmbarcado() {
        // Gradle roda os testes com o diretório do módulo `app` como working dir.
        val pasta = java.io.File("src/main/assets/previas")
        assertTrue("pasta de prévias não encontrada: ${pasta.absolutePath}", pasta.isDirectory)
        val vozes = VoiceCatalog.forEngine("onnx") + VoiceCatalog.forEngine("kokoro")
        assertTrue("catálogo offline vazio", vozes.isNotEmpty())
        val problemas = mutableListOf<String>()
        // Tiny-Voca (sem prévia no momento do teste), KittenTTS 2 e Supertonic V3 (sintetizam após download).
        for (voz in vozes.filterNot {
            it.id.startsWith("tinyvoca-") || it.id.startsWith("kitten-") || it.id.startsWith("supertonic-v3-")
        }) {
            for (idioma in listOf("pt", "es", "en")) {
                val nome = VoiceCatalog.previewAssetName(voz.id, idioma)
                if (nome == null) {
                    problemas.add("${voz.id}: sem nome de clipe")
                } else if (!java.io.File(pasta, nome).isFile) {
                    problemas.add("${voz.id} ($idioma): $nome ausente")
                }
            }
        }
        assertTrue("clipes faltando: $problemas", problemas.isEmpty())
    }
}
