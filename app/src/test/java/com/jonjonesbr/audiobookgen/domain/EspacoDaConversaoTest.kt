package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EspacoDaConversaoTest {

    @Test
    fun `abaixo, igual e acima do minimo`() {
        assertEquals(SituacaoDeEspaco.INSUFICIENTE, classificarEspaco(livre = 99, previsto = 200, minimo = 100))
        assertEquals(SituacaoDeEspaco.RISCO, classificarEspaco(livre = 100, previsto = 200, minimo = 100))
        assertEquals(SituacaoDeEspaco.RISCO, classificarEspaco(livre = 101, previsto = 200, minimo = 100))
    }

    @Test
    fun `previsao sozinha nunca comprova insuficiencia`() {
        assertEquals(SituacaoDeEspaco.RISCO, classificarEspaco(livre = 0, previsto = 200))
        assertEquals(SituacaoDeEspaco.SUFICIENTE, classificarEspaco(livre = 200, previsto = 200))
    }

    @Test
    fun `sem duracao ou sem capacidade fica desconhecido`() {
        assertNull(picoDaConversao(null, 48_000, 4))
        assertNull(picoDaConversao(0, 48_000, 4))
        assertEquals(SituacaoDeEspaco.DESCONHECIDO, classificarEspaco(livre = 100, previsto = null))
        assertEquals(SituacaoDeEspaco.DESCONHECIDO, classificarEspaco(livre = null, previsto = 100))
        assertEquals(SituacaoDeEspaco.DESCONHECIDO, classificarEspaco(livre = -1, previsto = 100))
    }

    @Test
    fun `pico soma as copias e nao estoura`() {
        assertEquals(240_000L, picoDaConversao(10, 6_000, 4))
        assertEquals(Long.MAX_VALUE, picoDaConversao(Long.MAX_VALUE / 2, 48_000, 4))
    }

    @Test
    fun `motor com cache de audio tem uma copia a mais`() {
        assertEquals(5L, copiasNoPico("edge"))
        assertEquals(5L, copiasNoPico("gemini"))
        assertEquals(5L, copiasNoPico("openrouter"))
        assertEquals(4L, copiasNoPico("elevenlabs"))
        assertEquals(4L, copiasNoPico("onnx"))
    }

    @Test
    fun `taxa do bloco segue o motor e a voz`() {
        assertEquals(6_000L, bytesPorSegundoDoBloco("pt-BR-AntonioNeural", "edge"))
        assertEquals(16_000L, bytesPorSegundoDoBloco("elevenlabs-x", "elevenlabs"))
        assertEquals(88_200L, bytesPorSegundoDoBloco("supertonic-M1", "onnx"))
        assertEquals(48_000L, bytesPorSegundoDoBloco("Aoede", "gemini"))
    }
}
