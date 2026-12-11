package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KittenVozesTest {

    @Test fun catalogoTemSeisPacotesETrintaVozesUnicas() {
        assertEquals(6, KittenVozes.pacotes.size)
        assertEquals(30, KittenVozes.todas.size)
        assertEquals(30, KittenVozes.todas.map { it.voiceId }.toSet().size)
        assertEquals(8, KittenVozes.todas.count { it.idiomaTag == "pt-BR" })
        assertEquals(14, KittenVozes.todas.count { it.idiomaTag == "en-US" })
        assertEquals(8, KittenVozes.todas.count { it.idiomaTag == "es-ES" })
        assertFalse(KittenVozes.ehKitten("kitten-mini-pt-beatriz"))
    }

    @Test fun todaVozResolvePacoteERevisaoEHashesSaoValidos() {
        val hex64 = Regex("^[0-9a-f]{64}$")
        for (voz in KittenVozes.todas) {
            assertTrue(KittenVozes.ehKitten(voz.voiceId))
            val pacoteId = KittenVozes.pacoteDaVoz(voz.voiceId)
            assertNotNull(pacoteId)
            assertNotNull(KittenVozes.pacote(pacoteId!!))
            assertTrue(KittenVozes.bytesDoPacote(pacoteId) > 0L)
            assertNotNull(KittenVozes.revisaoCache(voz.voiceId))
        }
        for (pacote in KittenVozes.pacotes) {
            assertTrue(pacote.sha256Arquivos.isNotEmpty())
            assertTrue(pacote.sha256Arquivos.values.all { hex64.matches(it) })
        }
        assertFalse(KittenVozes.ehKitten("kokoro-pf-dora"))
        assertNull(KittenVozes.pacoteDaVoz("desconhecida"))
    }
}
