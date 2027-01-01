package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.domain.DetectedSpeaker
import com.jonjonesbr.audiobookgen.domain.SpeakerGender
import com.jonjonesbr.audiobookgen.domain.SpeakerGenderInferrer
import com.jonjonesbr.audiobookgen.domain.SpeakerVoiceSuggester
import com.jonjonesbr.audiobookgen.util.VoiceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakerVoiceSuggesterTest {

    private fun voz(
        id: String,
        masculina: Boolean,
        idioma: String = "pt-BR",
        generoConhecido: Boolean = true,
        generica: Boolean = false,
        baixarNoSistema: Boolean = false,
        motor: String = "kokoro"
    ) = VoiceOption(
        id = id, name = id, language = idioma, isMale = masculina, engine = motor,
        isGenerico = generica, precisaBaixarNoSistema = baixarNoSistema, generoConhecido = generoConhecido
    )

    private fun personagem(id: String, nome: String = id, falas: Int = 5) =
        DetectedSpeaker("character:$id", nome, falas)

    // ── Gênero ────────────────────────────────────────────────────────────────

    @Test fun titulosDefinemOGenero() {
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Dona Rosa", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Senhor Silva", emptyList()))
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Rainha", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Tio Vânia", emptyList()))
    }

    @Test fun domOuDonaAbreviadoUsaONomeQueVemDepois() {
        val textos = listOf("Vi o D. Pedro.", "Era o D. Pedro.", "E o D. Pedro saiu.")
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("D. Maria", textos))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("D. Pedro", textos))
    }

    @Test fun terminacaoDefineOGeneroQuandoNaoHaEvidenciaMelhor() {
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Marina", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Pedro", emptyList()))
        assertEquals(SpeakerGender.UNKNOWN, SpeakerGenderInferrer.infer("Alex", emptyList()))
    }

    @Test fun nomesComunsFogemDaRegraDaTerminacao() {
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Isabel", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Luca", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Ford", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Marvin", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Eddie", emptyList()))
    }

    @Test fun artigoInicialDoPapelDefineGenero() {
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("O velho", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("O computador", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("O barman", emptyList()))
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("A voz", emptyList()))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Pensador Profundo", emptyList()))
    }

    @Test fun pistasContextuaisIdentificamNomesDeFiccao() {
        val textos = listOf(
            "Viu Trillian no meio da multidão. Era uma garota muito inteligente.",
            "Trillian estava debruçada sobre os controles. Ela sorriu.",
            "Zaphod estava animado com o plano. Ele ligou os motores.",
            "Do Zaphod ninguém esperava outra coisa."
        )
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Trillian", textos))
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Zaphod", textos))
    }

    @Test fun artigoAntesDoNomeDesempataQuandoHaEvidenciaSuficiente() {
        val textos = listOf("Ontem vi a Kim no mercado.", "Depois a Kim voltou para casa.")
        assertEquals(SpeakerGender.FEMALE, SpeakerGenderInferrer.infer("Kim", textos))
        val masculino = listOf("Chamei o Ariel.", "O pai levou o Ariel embora.")
        assertEquals(SpeakerGender.MALE, SpeakerGenderInferrer.infer("Ariel", masculino))
    }

    @Test fun umaUnicaOcorrenciaDeArtigoNaoBasta() {
        assertEquals(SpeakerGender.UNKNOWN, SpeakerGenderInferrer.infer("Kim", listOf("Ontem vi a Kim.")))
    }

    // ── Sugestão de vozes ─────────────────────────────────────────────────────

    @Test fun sugereVozesDistintasCompativeisComOGenero() {
        val candidatas = listOf(voz("f1", false), voz("m1", true), voz("f2", false))
        val personagens = listOf(personagem("ana"), personagem("bia"), personagem("caio"))
        val genero = mapOf(
            "character:ana" to SpeakerGender.FEMALE,
            "character:bia" to SpeakerGender.FEMALE,
            "character:caio" to SpeakerGender.MALE
        )

        val resultado = SpeakerVoiceSuggester.suggest(personagens, genero, candidatas, "narrador", "pt-BR") { true }

        assertEquals(listOf("f1", "f2", "m1"), resultado.map { it.voice?.id })
    }

    @Test fun nuncaSugereAVozDoNarrador() {
        val candidatas = listOf(voz("narrador", false), voz("f2", false))
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana")), mapOf("character:ana" to SpeakerGender.FEMALE),
            candidatas, "narrador", "pt-BR"
        ) { true }
        assertEquals("f2", resultado.single().voice?.id)
    }

    @Test fun ignoraVozesNaoProntasGenericasEQuePrecisamDeDownloadNoSistema() {
        val candidatas = listOf(
            voz("naoPronta", false), voz("generica", false, generica = true),
            voz("sistema", false, baixarNoSistema = true), voz("ok", false)
        )
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana")), mapOf("character:ana" to SpeakerGender.FEMALE),
            candidatas, null, "pt-BR"
        ) { it.id != "naoPronta" }
        assertEquals("ok", resultado.single().voice?.id)
    }

    @Test fun mantemOIdiomaDoNarradorEPrefereMesmaRegiao() {
        val candidatas = listOf(
            voz("multi", false, idioma = "multilingual"), voz("pt-PT", false, idioma = "pt-PT"),
            voz("en", false, idioma = "en-US"), voz("br", false, idioma = "pt-BR")
        )
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana"), personagem("bia"), personagem("cida")),
            emptyMap(), candidatas, null, "pt-BR"
        ) { true }
        assertEquals(listOf("br", "pt-PT", "multi"), resultado.map { it.voice?.id })
    }

    @Test fun generoDesconhecidoAceitaQualquerVozEGeneroConfirmadoNaoUsaVozSemGenero() {
        val candidatas = listOf(voz("semGenero", false, generoConhecido = false))
        val desconhecido = SpeakerVoiceSuggester.suggest(
            listOf(personagem("alex")), emptyMap(), candidatas, null, "pt-BR"
        ) { true }
        assertEquals("semGenero", desconhecido.single().voice?.id)

        val feminino = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana")), mapOf("character:ana" to SpeakerGender.FEMALE),
            candidatas, null, "pt-BR"
        ) { true }
        assertNull(feminino.single().voice)
    }

    @Test fun reaproveitaVozSoQuandoAcabamAsDistintasDoMesmoGenero() {
        val candidatas = listOf(voz("f1", false))
        val genero = mapOf("character:ana" to SpeakerGender.FEMALE, "character:bia" to SpeakerGender.FEMALE)
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana"), personagem("bia")), genero, candidatas, null, "pt-BR"
        ) { true }
        assertEquals(listOf("f1", "f1"), resultado.map { it.voice?.id })
        assertNotEquals(null, resultado.first().voice)
        assertNull(resultado[0].voiceProfile)
        assertNotEquals(null, resultado[1].voiceProfile)
    }

    @Test fun mantemMesmoMotorComPerfisDeTimbreDistintosEmVezDeMisturarMotores() {
        val candidatas = listOf(
            voz("edge-f", false, motor = "edge"), voz("kokoro-f", false, motor = "kokoro"),
            voz("edge-f2", false, motor = "edge")
        )
        val genero = mapOf("character:ana" to SpeakerGender.FEMALE, "character:bia" to SpeakerGender.FEMALE)
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana"), personagem("bia")), genero, candidatas,
            narratorVoiceId = null, narratorLanguage = "pt-BR", narratorEngine = "kokoro"
        ) { true }
        assertEquals(listOf("kokoro-f", "kokoro-f"), resultado.map { it.voice?.id })
        assertNull(resultado[0].voiceProfile)
        assertNotEquals(null, resultado[1].voiceProfile)
    }

    @Test fun recorreAOutroMotorApenasQuandoMotorDoNarradorNaoTemVozDoGenero() {
        val candidatas = listOf(
            voz("piper-m1", true, motor = "piper"),
            voz("edge-f1", false, motor = "edge")
        )
        val genero = mapOf("character:trillian" to SpeakerGender.FEMALE, "character:ford" to SpeakerGender.MALE)
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("trillian"), personagem("ford")), genero, candidatas,
            narratorVoiceId = "piper-m0", narratorLanguage = "pt-BR", narratorEngine = "piper"
        ) { true }
        assertEquals(listOf("edge-f1", "piper-m1"), resultado.map { it.voice?.id })
    }

    @Test fun elencoFicaNoPacoteDoNarradorQuandoOMotorTemDoisPacotes() {
        val casos = mapOf(
            "phonon" to listOf("phonon-ptbr-clarice", "phonon-ptbr-isadora", "phonon-pt-clarice", "phonon-pt-isadora"),
            "pokka" to listOf(
                "pokka-mini-pt-alice", "pokka-mini-pt-bruna", "pokka-421m-pt-alice", "pokka-421m-pt-bruna"
            )
        )
        val genero = mapOf("character:ana" to SpeakerGender.FEMALE, "character:bia" to SpeakerGender.FEMALE)
        casos.forEach { (motor, ids) ->
            val (primeira, segunda) = ids.chunked(2)
            listOf(primeira, segunda).forEach { (narrador, outra) ->
                val resultado = SpeakerVoiceSuggester.suggest(
                    listOf(personagem("ana"), personagem("bia")), genero, ids.map { voz(it, false, motor = motor) },
                    narratorVoiceId = narrador, narratorLanguage = "pt-BR", narratorEngine = motor
                ) { true }
                assertEquals(listOf(outra, outra), resultado.map { it.voice?.id })
            }
        }
    }

    @Test fun nuncaCruzaGeneroMesmoComMaisPersonagensQueVozes() {
        val candidatas = listOf(
            voz("m1", true, motor = "edge"),
            voz("f1", false, motor = "edge"),
            voz("f2", false, motor = "edge")
        )
        val personagens = listOf(personagem("ford"), personagem("arthur"), personagem("zaphod"))
        val genero = personagens.associate { it.id to SpeakerGender.MALE }
        val resultado = SpeakerVoiceSuggester.suggest(
            personagens, genero, candidatas,
            narratorVoiceId = "m0", narratorLanguage = "pt-BR", narratorEngine = "edge"
        ) { true }
        assertEquals(listOf("m1", "m1", "m1"), resultado.map { it.voice?.id })
        assertNull(resultado[0].voiceProfile)
        assertNotEquals(resultado[1].voiceProfile, resultado[2].voiceProfile)
    }

    @Test fun semNenhumaVozElegivelDevolveSugestaoSemVoz() {
        val resultado = SpeakerVoiceSuggester.suggest(
            listOf(personagem("ana")), emptyMap(), emptyList(), null, "pt-BR"
        ) { true }
        assertNull(resultado.single().voice)
    }
}
