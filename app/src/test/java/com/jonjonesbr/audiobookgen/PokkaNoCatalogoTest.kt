package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** O Pokka nas listas de vozes: dois pacotes (Mini e 421M) com 23 vozes cada, prévias e motor pelo prefixo. */
class PokkaNoCatalogoTest {

    @Test fun pokkaTemQuarentaESeisVozesEmDoisPacotesProprios() {
        val vozes = VoiceCatalog.forEngine("pokka")
        assertEquals(46, vozes.size)
        assertEquals(46, vozes.map { it.id }.distinct().size)
        assertTrue(vozes.all { it.engine == "pokka" && it.id.startsWith("pokka-") })
        assertEquals(23, vozes.count { it.id.startsWith("pokka-mini-") })
        assertEquals(23, vozes.count { it.id.startsWith("pokka-421m-") })
        assertEquals("pokka-mini", VoiceCatalog.pacoteDaVoz("pokka-mini-pt-alice")?.id)
        assertEquals("pokka-421m", VoiceCatalog.pacoteDaVoz("pokka-421m-pt-alice")?.id)
        assertEquals("pokka-421m", VoiceCatalog.modelRootId("pokka-421m-en-audrey"))
    }

    @Test fun descricaoDaVozNomeiaOModeloCorreto() {
        assertEquals(
            "Pokka Mini · Português do Brasil · offline",
            VoiceCatalog.find("pokka", "pokka-mini-pt-alice")?.description
        )
        assertEquals(
            "Pokka 421M · English · offline",
            VoiceCatalog.find("pokka", "pokka-421m-en-audrey")?.description
        )
        assertEquals(
            "Pokka Mini · Español · offline",
            VoiceCatalog.find("pokka", "pokka-mini-es-paloma")?.description
        )
    }

    @Test fun pacotesTemTamanhoIdiomasESemExigenciaDeAparelho() {
        val mini = VoiceCatalog.pacoteDaVoz("pokka-mini-pt-alice")!!
        val modelo421 = VoiceCatalog.pacoteDaVoz("pokka-421m-pt-alice")!!
        assertEquals(157, mini.tamanhoDownloadMb)
        assertEquals(492, modelo421.tamanhoDownloadMb)
        assertEquals(listOf("pt", "en", "es"), mini.idiomas)
        assertEquals(listOf("pt", "en", "es"), modelo421.idiomas)
        assertTrue(mini.compativel() && modelo421.compativel())
    }

    @Test fun pokkaEhResolvidoPeloPrefixoEFicaNaSelecao() {
        assertEquals("pokka", VoiceCatalog.effectiveEngine("pokka-mini-en-audrey", "edge"))
        assertEquals("pokka", VoiceCatalog.effectiveEngine("pokka-421m-es-paloma", "edge"))
        assertTrue(VoiceCatalog.forVoiceSelection().any { it.id == "pokka-mini-pt-alice" })
        assertEquals("pokka", VoiceCatalog.find("pokka", "pokka-mini-pt-alice")?.engine)
    }

    @Test fun pocketNaoEConfundidoComPokka() {
        assertFalse(com.jonjonesbr.audiobookgen.tts.PokkaVozes.ehPokka("pocket-ptbr-rafael"))
        assertEquals("pocket", VoiceCatalog.effectiveEngine("pocket-ptbr-rafael", "edge"))
        assertNull(VoiceCatalog.find("pokka", "pocket-ptbr-rafael"))
    }

    @Test fun pokkaUsaClipeEmbarcadoEnquantoOPacoteNaoEstaBaixado() {
        assertEquals("pokka-preview-mini-pt-alice.mp3", VoiceCatalog.previewAssetName("pokka-mini-pt-alice"))
        assertEquals("pokka-preview-421m-en-audrey.mp3", VoiceCatalog.previewAssetName("pokka-421m-en-audrey"))
        assertTrue(VoiceCatalog.usarClipeEmbarcadoPrimeiro("pokka-mini-pt-alice", pacotePronto = false))
        assertFalse(VoiceCatalog.usarClipeEmbarcadoPrimeiro("pokka-mini-pt-alice", pacotePronto = true))
    }
}
