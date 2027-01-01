package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ZonosVozesTest {
    @Test
    fun catalogoTemVinteEDuasVozesComIdsUnicosEPrefixo() {
        val vozes = ZonosVozes.todas
        assertEquals(22, vozes.size)
        assertEquals(vozes.size, vozes.map { it.voiceId }.toSet().size)
        assertTrue(vozes.all { it.voiceId.startsWith(ZonosVozes.PREFIXO) })
        assertTrue(vozes.all { ZonosVozes.ehZonos(it.voiceId) })
        assertFalse(ZonosVozes.ehZonos("moss-ptbr-1"))
    }

    @Test
    fun idiomaSaiDoLocaleAntesDoHifen() {
        val vozes = ZonosVozes.todas
        assertEquals(10, vozes.count { it.idioma == "pt" })
        assertEquals(10, vozes.count { it.idioma == "en" })
        assertEquals(2, vozes.count { it.idioma == "es" })
        assertTrue(vozes.filter { it.idioma == "pt" }.all { it.locale == "pt-BR" })
    }

    @Test
    fun specPeloIdDevolveAVozOuNulo() {
        assertEquals("Leonor", ZonosVozes.spec("zonos3-pt-leonor")?.nome)
        assertEquals("zonos/pt-leonor.f32", ZonosVozes.spec("zonos3-pt-leonor")?.asset)
        assertNull(ZonosVozes.spec("zonos3-pt-inexistente"))
        assertNull(ZonosVozes.spec("moss-ptbr-1"))
    }

    @Test
    fun cadaVozTemVetorDe768BytesEPreviaEmAssets() {
        val pastaVozes = localizar("src/main/assets/zonos", "app/src/main/assets/zonos")
        val pastaPrevias = localizar("src/main/assets/previas", "app/src/main/assets/previas")
        for (spec in ZonosVozes.todas) {
            val vetor = File(pastaVozes, spec.asset.removePrefix("zonos/"))
            assertEquals("tamanho divergente para ${spec.voiceId}", 768L, vetor.length())
            val previa = File(pastaPrevias, "zonos-preview-${spec.voiceId.removePrefix(ZonosVozes.PREFIXO)}.mp3")
            assertTrue("prévia ausente para ${spec.voiceId}", previa.isFile)
        }
    }

    @Test
    fun nenhumArquivoSobraNasPastasDeVozesEPrevias() {
        val pastaVozes = localizar("src/main/assets/zonos", "app/src/main/assets/zonos")
        val pastaPrevias = localizar("src/main/assets/previas", "app/src/main/assets/previas")
        val esperados = ZonosVozes.todas.map { it.asset.removePrefix("zonos/") }.toSet()
        assertEquals(esperados, pastaVozes.list()?.toSet())
        val previas = pastaPrevias.list().orEmpty().filter { it.startsWith("zonos-preview-") }
        assertEquals(22, previas.size)
    }

    private fun localizar(vararg candidatos: String): File {
        val arquivos = candidatos.map { File(it) }
        return arquivos.firstOrNull { it.isDirectory }
            ?: error("Pasta não encontrada. Procurada em: ${arquivos.map { it.absolutePath }}")
    }
}
