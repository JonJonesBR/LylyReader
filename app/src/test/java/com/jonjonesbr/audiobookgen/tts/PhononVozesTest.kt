package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhononVozesTest {

    @Test
    fun `ids de voz sao unicos e comecam com o prefixo do motor`() {
        val ids = PhononVozes.todas.map { it.voiceId }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.startsWith(PhononVozes.PREFIXO) })
    }

    @Test
    fun `hash ids sao unicos e cada idioma e um dos tres suportados`() {
        val hashes = PhononVozes.todas.map { it.hashId }
        assertEquals(hashes.size, hashes.toSet().size)
        assertTrue(PhononVozes.todas.all { it.idioma in setOf("pt", "en", "es") })
    }

    @Test
    fun `ha doze vozes em portugues do Brasil, seis femininas e seis masculinas`() {
        val pt = PhononVozes.todas.filter { it.idioma == "pt" }
        assertEquals(12, pt.size)
        assertEquals(6, pt.count { it.feminina })
    }

    @Test
    fun `ids sao ascii simples, sem acento nem espaco`() {
        assertTrue(PhononVozes.todas.all { v -> v.voiceId.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } })
        assertNotNull(PhononVozes.spec("phonon-ptbr-debora"))
    }

    @Test
    fun `spec e ehPhonon reconhecem so vozes do motor`() {
        assertTrue(PhononVozes.ehPhonon("phonon-ptbr-clarice"))
        assertFalse(PhononVozes.ehPhonon("pocket-ptbr-rafael"))
        assertNull(PhononVozes.spec("phonon-inexistente"))
    }

    @Test
    fun `pacote tem o modelo, o tokenizer e um arquivo por voz, e os sha256 tem 64 hex`() {
        val caminhos = PhononVozes.arquivos.map { it.caminho }
        assertTrue("model.q8.gguf" in caminhos && "tokenizer.json" in caminhos && "config.json" in caminhos)
        assertEquals(4 + PhononVozes.todas.size, caminhos.size)
        val hex = Regex("[0-9a-f]{64}")
        assertTrue(PhononVozes.arquivos.mapNotNull { it.sha256 }.all { hex.matches(it) })
        assertEquals(PhononVozes.arquivos.sumOf { it.bytes }, PhononVozes.bytesDoPacote)
    }

    @Test
    fun `arquivos da voz sao o modelo mais o arquivo dela`() {
        val spec = PhononVozes.spec("phonon-ptbr-clarice")!!
        val caminhos = PhononVozes.arquivosDaVoz(spec).map { it.caminho }
        assertTrue("voices/${spec.hashId}.safetensors" in caminhos)
        assertEquals(5, caminhos.size)
    }
}
