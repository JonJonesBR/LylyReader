package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O ZONOS3-Mini nas listas de vozes e a regra que esconde pacote incompatível com o aparelho. */
class ZonosNoCatalogoTest {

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
}
