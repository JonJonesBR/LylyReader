package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrdemDasVozesTest {

    private fun voz(id: String, idioma: String = "pt-BR", motor: String = "edge") =
        VoiceOption(id, id, idioma, false, motor)

    private fun ids(vozes: List<VoiceOption>) = vozes.map { it.id }

    @Test fun atualDepoisFavoritaProntaFavoritaAusenteInstaladaEDemais() {
        val vozes = listOf(
            voz("outra"), voz("instalada"), voz("fav-ausente"), voz("atual", "en-US"), voz("fav-pronta")
        )
        val idioma = IdiomaDoSeletor.resolver(vozes, "pt-BR", "en-US", "en-US")
        val grupos = VoiceCatalog.agruparPorIdiomaPreferido(vozes, idioma)
        val atual = "atual"
        val prontas = setOf("instalada", "fav-pronta", atual)

        val ordenadas = OrdemDasVozes.ordenar(
            grupos.recomendadas.filterNot { it.id == atual }, setOf("fav-ausente", "fav-pronta")
        ) { it.id in prontas }

        assertEquals(listOf("fav-pronta", "fav-ausente", "instalada", "outra"), ids(ordenadas))
        assertEquals(listOf("atual"), ids(grupos.outras))
    }

    @Test fun empatesMantemAOrdemRecebida() {
        val vozes = listOf(voz("c"), voz("a"), voz("b"), voz("d"))
        assertEquals(listOf("c", "a", "b", "d"), ids(OrdemDasVozes.ordenar(vozes, emptySet()) { true }))
        assertEquals(listOf("a", "d", "c", "b"), ids(OrdemDasVozes.ordenar(vozes, setOf("d", "a")) { false }))
    }

    @Test fun variantesRegionaisDoEspanholFicamNoMesmoGrupo() {
        val vozes = listOf(voz("mx", "es-MX"), voz("br"), voz("ar", "es-AR"))
        val idioma = IdiomaDoSeletor.resolver(vozes, "es-ES", "pt-BR", "en-US")
        val grupos = VoiceCatalog.agruparPorIdiomaPreferido(vozes, idioma)
        assertEquals(listOf("ar", "mx"), ids(OrdemDasVozes.ordenar(grupos.recomendadas, setOf("ar", "br")) { true }))
    }

    @Test fun idiomaVazioECatalogoVazio() {
        val vozes = listOf(voz("a"), voz("b"))
        val semIdioma = VoiceCatalog.agruparPorIdiomaPreferido(vozes, "")
        assertTrue(semIdioma.recomendadas.isEmpty())
        assertEquals(listOf("b", "a"), ids(OrdemDasVozes.ordenar(semIdioma.outras, setOf("b")) { true }))
        assertTrue(OrdemDasVozes.emSecoes(emptyList(), setOf("sumida"), { false }) { true }.isEmpty())
    }

    @Test fun prontasAntesValeDentroDaSecaoENaoEntreSecoes() {
        val vozes = listOf(
            voz("online"),
            voz("por-baixar", motor = "onnx"),
            voz("baixada", motor = "onnx"),
            voz("sistema", motor = "android"),
            voz("minha", motor = "pocket"),
            voz("fav"),
            voz("phonon-ptbr-manuela-lu", motor = "phonon"),
            voz("kokoro-pf-dora", motor = "kokoro")
        )

        val prontas = setOf("baixada", "kokoro-pf-dora")
        val secoes = OrdemDasVozes.emSecoes(vozes, setOf("fav"), { it.id == "minha" }) { it.id in prontas }

        assertEquals(
            listOf(
                SecaoDaVoz.FAVORITAS to listOf("fav"),
                SecaoDaVoz.SUAS_VOZES to listOf("minha"),
                SecaoDaVoz.RECOMENDADAS to listOf("kokoro-pf-dora", "phonon-ptbr-manuela-lu"),
                SecaoDaVoz.NO_APARELHO to listOf("baixada"),
                SecaoDaVoz.MAIS_MOTORES to listOf("por-baixar"),
                SecaoDaVoz.ONLINE to listOf("online"),
                SecaoDaVoz.SEM_SECAO to listOf("sistema")
            ),
            secoes.map { it.secao to ids(it.vozes) }
        )
    }

    @Test fun recomendadasPorPerfilFicamAntesDeNoAparelhoEMaisMotoresMesmoSemDownload() {
        val vozes = listOf(
            voz("online"),
            voz("supertonic-pronta", motor = "onnx"),
            voz("supertonic-pendente", motor = "onnx"),
            voz("phonon-ptbr-manuela-lu", motor = "phonon"),
            voz("phonon-ptbr-isadora", motor = "phonon"),
            voz("moss-ptbr-iasmin", motor = "moss"),
            voz("kokoro-pf-dora", motor = "kokoro"),
            voz("phonon-ptbr-davi", motor = "phonon"),
            voz("minha", motor = "pocket")
        )

        val secoes = OrdemDasVozes.emSecoes(
            vozes, setOf("phonon-ptbr-davi"), { it.id == "minha" }
        ) { it.id == "supertonic-pronta" }

        assertEquals(
            listOf(
                SecaoDaVoz.FAVORITAS to listOf("phonon-ptbr-davi"),
                SecaoDaVoz.SUAS_VOZES to listOf("minha"),
                SecaoDaVoz.RECOMENDADAS to listOf("phonon-ptbr-manuela-lu", "moss-ptbr-iasmin", "kokoro-pf-dora"),
                SecaoDaVoz.NO_APARELHO to listOf("supertonic-pronta"),
                SecaoDaVoz.MAIS_MOTORES to listOf("supertonic-pendente", "phonon-ptbr-isadora"),
                SecaoDaVoz.ONLINE to listOf("online")
            ),
            secoes.map { it.secao to ids(it.vozes) }
        )
    }

    @Test fun perfilRecomendadoClassificaEquilibradoExpressivoEUltraleve() {
        assertEquals(
            PerfilRecomendacao.EQUILIBRADO,
            OrdemDasVozes.perfilRecomendado(voz("phonon-ptbr-manuela-lu", motor = "phonon"))
        )
        assertEquals(
            PerfilRecomendacao.EQUILIBRADO,
            OrdemDasVozes.perfilRecomendado(voz("phonon-en-zoey", idioma = "en-US", motor = "phonon"))
        )
        assertEquals(
            PerfilRecomendacao.EXPRESSIVO_PT_BR,
            OrdemDasVozes.perfilRecomendado(voz("moss-ptbr-iasmin", motor = "moss"))
        )
        assertEquals(
            PerfilRecomendacao.ULTRALEVE,
            OrdemDasVozes.perfilRecomendado(voz("kokoro-pf-dora", motor = "kokoro"))
        )
        assertEquals(
            PerfilRecomendacao.ULTRALEVE,
            OrdemDasVozes.perfilRecomendado(voz("kokoro-em-alex", idioma = "es-ES", motor = "kokoro"))
        )
        assertNull(OrdemDasVozes.perfilRecomendado(voz("supertonic-v3-f1", motor = "onnx")))
        assertNull(OrdemDasVozes.perfilRecomendado(voz("phonon-ptbr-isadora", motor = "phonon")))
    }

    @Test fun perfilPremiumEhDoZonosEMarcaAsSeisVozesMaisNaturais() {
        assertEquals(
            PerfilRecomendacao.PREMIUM,
            OrdemDasVozes.perfilRecomendado(voz("zonos3-pt-leonor", motor = "zonos"))
        )
        assertEquals(
            PerfilRecomendacao.PREMIUM,
            OrdemDasVozes.perfilRecomendado(voz("zonos3-es-rodrigo", idioma = "es-ES", motor = "zonos"))
        )
        assertNull(OrdemDasVozes.perfilRecomendado(voz("zonos3-pt-elisa", motor = "zonos")))
    }

    @Test fun premiumFicaDepoisDasOutrasRecomendadasMesmoQuandoJaBaixado() {
        val vozes = listOf(
            voz("zonos3-pt-leonor", motor = "zonos"),
            voz("phonon-ptbr-manuela-lu", motor = "phonon"),
            voz("moss-ptbr-iasmin", motor = "moss")
        )

        val secoes = OrdemDasVozes.emSecoes(vozes, emptySet(), { false }) { it.id == "zonos3-pt-leonor" }

        assertEquals(
            listOf("phonon-ptbr-manuela-lu", "moss-ptbr-iasmin", "zonos3-pt-leonor"),
            ids(secoes.single { it.secao == SecaoDaVoz.RECOMENDADAS }.vozes)
        )
    }

    @Test fun pokkaMiniRecomendadaSoAsVozesEscolhidasDoModelo() {
        assertEquals(
            PerfilRecomendacao.EQUILIBRADO,
            OrdemDasVozes.perfilRecomendado(voz("pokka-mini-pt-alice", motor = "pokka"))
        )
        assertEquals(
            PerfilRecomendacao.EQUILIBRADO,
            OrdemDasVozes.perfilRecomendado(voz("pokka-mini-es-matias", idioma = "es-MX", motor = "pokka"))
        )
        assertNull(OrdemDasVozes.perfilRecomendado(voz("pokka-421m-pt-alice", motor = "pokka")))
    }
}
