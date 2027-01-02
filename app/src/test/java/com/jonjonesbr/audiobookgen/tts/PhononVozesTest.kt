package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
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
    fun `hash ids sao unicos dentro de cada pacote e cada idioma e um dos tres suportados`() {
        PhononVozes.PACOTES.forEach { pacote ->
            val hashes = PhononVozes.doPacote(pacote).map { it.hashId }
            assertEquals(hashes.size, hashes.toSet().size)
        }
        assertTrue(PhononVozes.todas.all { it.idioma in setOf("pt", "en", "es") })
    }

    @Test
    fun `ha doze vozes em portugues do Brasil no multilingue, seis femininas e seis masculinas`() {
        val pt = PhononVozes.doPacote(PhononVozes.PACOTE_ID).filter { it.idioma == "pt" }
        assertEquals(12, pt.size)
        assertEquals(6, pt.count { it.feminina })
    }

    @Test
    fun `pacote multilingue tem 37 vozes e o so portugues tem 12, nessa ordem no total`() {
        assertEquals(37, PhononVozes.doPacote(PhononVozes.PACOTE_ID).size)
        assertEquals(12, PhononVozes.doPacote(PhononVozes.PACOTE_PT).size)
        assertEquals(49, PhononVozes.todas.size)
        assertEquals(PhononVozes.PACOTE_ID, PhononVozes.todas.first().pacoteId)
        assertEquals(PhononVozes.PACOTE_PT, PhononVozes.todas.last().pacoteId)
    }

    @Test
    fun `pacote so portugues traz as 12 vozes pt com os mesmos hashes e sha256 e nomes distintos do multilingue`() {
        val multi = PhononVozes.doPacote(PhononVozes.PACOTE_ID).filter { it.idioma == "pt" }
        val todosNomesMulti = PhononVozes.doPacote(PhononVozes.PACOTE_ID).map { it.nome }.toSet()
        val soPt = PhononVozes.doPacote(PhononVozes.PACOTE_PT)
        assertTrue(soPt.all { it.idioma == "pt" && it.voiceId.startsWith("phonon-pt-") })
        assertEquals(12, soPt.map { it.nome }.toSet().size)
        assertTrue(soPt.none { it.nome in todosNomesMulti })
        assertEquals(multi.map { it.hashId }, soPt.map { it.hashId })
        assertEquals(multi.map { it.sha256 }, soPt.map { it.sha256 })
        assertEquals(multi.map { it.feminina }, soPt.map { it.feminina })
    }

    @Test
    fun `ids antigos e revisao de cache antiga continuam iguais`() {
        assertNotNull(PhononVozes.spec("phonon-ptbr-isadora"))
        assertNotNull(PhononVozes.spec("phonon-en-zoey"))
        assertEquals("phonon-40m", PhononVozes.PACOTE_ID)
        assertEquals("phonon-40m-multilingual-q8-v1", PhononVozes.revisaoCache("phonon-ptbr-isadora"))
        assertEquals("phonon-40m-multilingual-q8-v1", PhononVozes.revisaoCache("phonon-en-zoey"))
        assertEquals("phonon-40m-pt-q8-v1", PhononVozes.revisaoCache("phonon-pt-isadora"))
    }

    @Test
    fun `voz do pacote so portugues e reconhecida pelo pacote e pelo rotulo PT`() {
        assertTrue(PhononVozes.ehPacotePt("phonon-pt-isadora"))
        assertFalse(PhononVozes.ehPacotePt("phonon-ptbr-isadora"))
        assertFalse(PhononVozes.ehPacotePt("phonon-inexistente"))
        assertEquals(PhononVozes.PACOTE_PT, PhononVozes.spec("phonon-pt-davi")?.pacoteId)
    }

    @Test
    fun `o catalogo leva cada voz ao seu pacote`() {
        assertEquals("phonon-40m", VoiceCatalog.pacoteDaVoz("phonon-ptbr-isadora")?.id)
        assertEquals("phonon-40m-pt", VoiceCatalog.pacoteDaVoz("phonon-pt-isadora")?.id)
        val pacotePt = VoiceCatalog.pacotesRegistrados().first { it.id == "phonon-40m-pt" }
        assertEquals("phonon", pacotePt.engine)
        assertEquals(78, pacotePt.tamanhoDownloadMb)
        assertEquals(listOf("pt"), pacotePt.idiomas)
        assertEquals(12, pacotePt.vozes.size)
        assertTrue(pacotePt.vozes.all { it.language == "pt-BR" })
    }

    @Test
    fun `caminhos e bytes sao por pacote`() {
        assertEquals("phonon/40m", PhononVozes.pastaLocal(PhononVozes.PACOTE_ID))
        assertEquals("phonon/40m-pt", PhononVozes.pastaLocal(PhononVozes.PACOTE_PT))
        val bytesPt = PhononVozes.arquivos(PhononVozes.PACOTE_PT).sumOf { it.bytes }
        assertEquals(bytesPt, PhononVozes.bytesDoPacote(PhononVozes.PACOTE_PT))
        val bytesMulti = PhononVozes.bytesDoPacote(PhononVozes.PACOTE_ID)
        assertTrue(PhononVozes.bytesDoPacote(PhononVozes.PACOTE_PT) < bytesMulti)
        val modeloPt = PhononVozes.arquivos(PhononVozes.PACOTE_PT).take(4)
        assertTrue(modeloPt.all { it.url.contains("/phonon/40m-pt/") })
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
        val hex = Regex("[0-9a-f]{64}")
        PhononVozes.PACOTES.forEach { pacote ->
            val arquivos = PhononVozes.arquivos(pacote)
            val caminhos = arquivos.map { it.caminho }
            assertTrue("model.q8.gguf" in caminhos && "tokenizer.json" in caminhos && "config.json" in caminhos)
            assertEquals(4 + PhononVozes.doPacote(pacote).size, caminhos.size)
            assertTrue(arquivos.mapNotNull { it.sha256 }.all { hex.matches(it) })
            assertEquals(arquivos.sumOf { it.bytes }, PhononVozes.bytesDoPacote(pacote))
        }
    }

    @Test
    fun `arquivos da voz sao o modelo mais o arquivo dela`() {
        val spec = PhononVozes.spec("phonon-ptbr-clarice")!!
        val caminhos = PhononVozes.arquivosDaVoz(spec).map { it.caminho }
        assertTrue("voices/${spec.hashId}.safetensors" in caminhos)
        assertEquals(5, caminhos.size)
    }
}
