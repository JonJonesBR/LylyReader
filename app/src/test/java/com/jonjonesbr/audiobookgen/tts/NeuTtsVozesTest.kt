package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NeuTtsVozesTest {
    @Test fun catalogoExpoeDozeVozesEmTresIdiomas() {
        val vozes = NeuTtsVozes.todas
        assertEquals(12, vozes.size)
        assertEquals(8, vozes.count { it.idioma == "pt" })
        assertEquals(2, vozes.count { it.idioma == "en" })
        assertEquals(2, vozes.count { it.idioma == "es" })
        assertEquals(vozes.size, vozes.map { it.voiceId }.toSet().size)
        assertEquals(vozes.size, vozes.map { it.arquivoMtv }.toSet().size)
        assertTrue(vozes.all { it.voiceId.startsWith(NeuTtsVozes.PREFIXO) })
        assertTrue(vozes.all { it.sha256.length == 64 })
        assertTrue(vozes.all { it.transcript.isNotBlank() })
        val embutidas = vozes.filter { it.embutidaNoApk }
        val remotas = vozes.filterNot { it.embutidaNoApk }
        assertEquals(6, embutidas.size)
        assertEquals(6, remotas.size)
        assertTrue(embutidas.all { it.urlMtv == null && it.idioma == "pt" })
        assertTrue(remotas.all { it.urlMtv?.endsWith("/${it.arquivoMtv}") == true })
    }

    @Test fun vozesEmbutidasNosAssetsBatemTamanhoESha256() {
        val embutidas = NeuTtsVozes.todas.filter { it.embutidaNoApk }
        assertEquals(6, embutidas.size)
        for (spec in embutidas) {
            val asset = requireNotNull(spec.assetMtv)
            val arquivo = localizar("src/main/assets/$asset", "app/src/main/assets/$asset")
            assertEquals("tamanho divergente para ${spec.voiceId}", spec.bytes, arquivo.length())
            assertEquals("sha256 divergente para ${spec.voiceId}", spec.sha256, sha256Hex(arquivo))
        }
    }

    @Test fun reconheceVozFixaEClonadaNoVoiceCatalog() {
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-camila"))
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-bruno"))
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-sofia"))
        assertNotNull(NeuTtsVozes.spec("neutts-ptbr-rafael"))
        assertNull(NeuTtsVozes.spec("neutts-inexistente"))
        assertTrue(NeuTtsVozes.ehNeuTts("neutts-ptbr-camila"))
        assertTrue(NeuTtsVozes.ehNeuTts("neutts-ptbr-sofia"))
        assertTrue(NeuTtsVozes.ehNeuTts("neutts-clone-123"))
        assertFalse(NeuTtsVozes.ehNeuTts("phonon-ptbr-debora"))
        assertEquals("neutts", VoiceCatalog.effectiveEngine("neutts-ptbr-camila", "edge"))
        assertEquals("neutts", VoiceCatalog.effectiveEngine("neutts-ptbr-sofia", "edge"))
        assertEquals("neutts", VoiceCatalog.effectiveEngine("neutts-clone-abc", "edge"))
        assertEquals(NeuTtsVozes.PACOTE_ID, VoiceCatalog.modelRootId("neutts-ptbr-bruno"))
        assertEquals(NeuTtsVozes.PACOTE_ID, VoiceCatalog.modelRootId("neutts-ptbr-rafael"))
    }

    @Test fun idiomaCurtoDeTagMapeiaPtEnEs() {
        assertEquals("pt", NeuTtsVozes.idiomaCurtoDeTag("pt-BR"))
        assertEquals("en", NeuTtsVozes.idiomaCurtoDeTag("en-US"))
        assertEquals("es", NeuTtsVozes.idiomaCurtoDeTag("es-ES"))
        assertEquals("pt", NeuTtsVozes.idiomaCurtoDeTag("fr-FR"))
    }

    private fun localizar(vararg candidatos: String): File {
        val arquivos = candidatos.map { File(it) }
        return arquivos.firstOrNull { it.isFile }
            ?: error("Arquivo não encontrado. Procurado em: ${arquivos.map { it.absolutePath }}")
    }
}
