package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// 32 valores de 4 bytes por quadro, como o motor exige.
private const val BYTES_POR_QUADRO = 128L

class PokkaVozesTest {
    @Test fun doisPacotesComAsMesmasVinteETresVozesCada() {
        assertEquals(listOf("pokka-mini", "pokka-421m"), PokkaVozes.PACOTES)
        assertEquals(23, PokkaVozes.doPacote(PokkaVozes.PACOTE_MINI).size)
        assertEquals(23, PokkaVozes.doPacote(PokkaVozes.PACOTE_421M).size)
        assertEquals(46, PokkaVozes.todas.size)
        val codigosMini = PokkaVozes.doPacote(PokkaVozes.PACOTE_MINI).map { it.codigo }
        val codigosGrandes = PokkaVozes.doPacote(PokkaVozes.PACOTE_421M).map { it.codigo }
        assertEquals(codigosMini, codigosGrandes)
    }

    @Test fun idsDasVozesSaoUnicos() {
        val ids = PokkaVozes.todas.map { it.voiceId }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun idDaVozSegueOPacoteMaisOCodigo() {
        assertEquals("pokka-mini-pt-alice", PokkaVozes.spec("pokka-mini-pt-alice")?.voiceId)
        assertEquals("pokka-421m-pt-alice", PokkaVozes.spec("pokka-421m-pt-alice")?.voiceId)
        assertEquals("pokka/pt-alice.f32", PokkaVozes.spec("pokka-mini-pt-alice")?.asset)
        assertEquals("Alice", PokkaVozes.spec("pokka-421m-pt-alice")?.nome)
    }

    @Test fun variedadeEIdiomaSeguemOLocale() {
        val alice = PokkaVozes.spec("pokka-mini-pt-alice")
        assertEquals("pt", alice?.idioma)
        assertEquals("pt-BR", alice?.variedade)
        assertEquals("en-GB", PokkaVozes.spec("pokka-421m-en-phoebe")?.variedade)
        assertEquals("en", PokkaVozes.spec("pokka-mini-en-phoebe")?.idioma)
        assertEquals("es", PokkaVozes.spec("pokka-mini-es-paloma")?.idioma)
        assertNull(PokkaVozes.spec("pokka-mini-es-paloma")?.variedade)
    }

    @Test fun vozInexistenteOuDeOutroMotorNaoEncontra() {
        assertNull(PokkaVozes.spec("pokka-mini-pt-inexistente"))
        assertNull(PokkaVozes.spec("pokka-pt-alice"))
        assertNull(PokkaVozes.spec("pocket-ptbr-rafael"))
        assertNull(PokkaVozes.spec("zonos3-pt-leonor"))
    }

    @Test fun prefixoEPacote421MSaoReconhecidosSemConfundirPocket() {
        assertTrue(PokkaVozes.ehPokka("pokka-mini-pt-alice"))
        assertFalse(PokkaVozes.ehPokka("pocket-ptbr-rafael"))
        assertTrue(PokkaVozes.eh421M("pokka-421m-pt-alice"))
        assertFalse(PokkaVozes.eh421M("pokka-mini-pt-alice"))
    }

    @Test fun cadaVozTemVetorDeQuadrosEPreviaParaOsDoisPacotes() {
        val pastaVozes = localizar("src/main/assets/pokka", "app/src/main/assets/pokka")
        val pastaPrevias = localizar("src/main/assets/previas", "app/src/main/assets/previas")
        for (spec in PokkaVozes.todas) {
            val vetor = File(pastaVozes, spec.asset.removePrefix("pokka/"))
            assertTrue("vetor ausente para ${spec.voiceId}", vetor.isFile)
            val quadrosInteiros = vetor.length() > 0L && vetor.length() % BYTES_POR_QUADRO == 0L
            assertTrue("vetor sem quadros inteiros para ${spec.voiceId}", quadrosInteiros)
            val previa = File(pastaPrevias, "pokka-preview-${spec.voiceId.removePrefix(PokkaVozes.PREFIXO)}.mp3")
            assertTrue("prévia ausente para ${spec.voiceId}", previa.isFile)
        }
    }

    @Test fun nenhumArquivoSobraNasPastasDeVozesEPrevias() {
        val pastaVozes = localizar("src/main/assets/pokka", "app/src/main/assets/pokka")
        val pastaPrevias = localizar("src/main/assets/previas", "app/src/main/assets/previas")
        val esperados = PokkaVozes.todas.map { it.asset.removePrefix("pokka/") }.toSet()
        assertEquals(esperados, pastaVozes.list()?.toSet())
        val previas = pastaPrevias.list().orEmpty().filter { it.startsWith("pokka-preview-") }
        val previasEsperadas = PokkaVozes.todas
            .map { "pokka-preview-${it.voiceId.removePrefix(PokkaVozes.PREFIXO)}.mp3" }
        assertEquals(previasEsperadas.toSet(), previas.toSet())
    }

    private fun localizar(vararg candidatos: String): File {
        val arquivos = candidatos.map { File(it) }
        return arquivos.firstOrNull { it.isDirectory }
            ?: error("Pasta não encontrada. Procurada em: ${arquivos.map { it.absolutePath }}")
    }
}
