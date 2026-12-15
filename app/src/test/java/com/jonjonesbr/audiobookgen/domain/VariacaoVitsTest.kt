package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.tts.TtsChunkCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariacaoVitsTest {

    @Test fun `padrao mantem os valores de antes`() {
        assertEquals(EscalasVits(0.667f, 0.8f), VariacaoVits.escalas(VariacaoVits.PADRAO))
    }

    @Test fun `cada nivel solta mais a variacao`() {
        val padrao = VariacaoVits.escalas(VariacaoVits.PADRAO)
        val viva = VariacaoVits.escalas(VariacaoVits.VIVA)
        val bemViva = VariacaoVits.escalas(VariacaoVits.BEM_VIVA)
        assertTrue(viva.ruido > padrao.ruido && bemViva.ruido > viva.ruido)
        assertTrue(viva.ruidoDuracao > padrao.ruidoDuracao && bemViva.ruidoDuracao > viva.ruidoDuracao)
    }

    @Test fun `nivel desconhecido cai no padrao`() {
        assertEquals(VariacaoVits.escalas(VariacaoVits.PADRAO), VariacaoVits.escalas(7))
        assertEquals("", VariacaoVits.sufixoCache(7))
    }

    @Test fun `cache do padrao continua valendo e os outros niveis nao se misturam`() {
        val voz = "abc123::0"
        assertEquals("base", TtsChunkCache.revisaoComVariacaoVits("base", voz, VariacaoVits.PADRAO))
        assertEquals("base-var1", TtsChunkCache.revisaoComVariacaoVits("base", voz, VariacaoVits.VIVA))
        assertEquals("base-var2", TtsChunkCache.revisaoComVariacaoVits("base", voz, VariacaoVits.BEM_VIVA))
    }

    @Test fun `vozes que nao sao importadas ignoram a variacao`() {
        assertEquals("base", TtsChunkCache.revisaoComVariacaoVits("base", "pocket-ptbr-rafael", VariacaoVits.VIVA))
    }
}
