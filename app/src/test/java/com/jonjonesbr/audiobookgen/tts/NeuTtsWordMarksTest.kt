package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.util.LeitorMarcasEdgeJson
import com.jonjonesbr.audiobookgen.util.MarcaPalavraEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NeuTtsWordMarksTest {
    @Test fun serializacaoFazRoundtripComLeitorMarcasEdgeJson() {
        val originais = listOf(
            MarcaPalavraEdge(inicioMs = 12L, fimMs = 240L, texto = "Olá,"),
            MarcaPalavraEdge(inicioMs = 250L, fimMs = 610L, texto = "\"mundo\""),
            MarcaPalavraEdge(inicioMs = 620L, fimMs = 980L, texto = "café\\pão"),
        )
        val json = NeuTtsWordMarks.serializarJson(originais)
        val lidas = LeitorMarcasEdgeJson.parse(json)
        assertEquals(originais, lidas)
    }

    @Test fun gravarSidecarGravaELeOuRemoveQuandoVazio() {
        val dir = createTempDir(prefix = "neutts-marks")
        try {
            val audio = File(dir, "bloco.wav").apply { writeBytes(ByteArray(4)) }
            val marcas = listOf(MarcaPalavraEdge(0L, 300L, "Capítulo"))
            NeuTtsWordMarks.gravarSidecar(audio, marcas)
            val sidecar = NeuTtsWordMarks.sidecarDe(audio)
            assertTrue(sidecar.isFile)
            assertEquals(marcas, LeitorMarcasEdgeJson.carregarSidecar(audio))

            NeuTtsWordMarks.gravarSidecar(audio, emptyList())
            assertFalse(sidecar.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun fatiarParaStreamRespeitaLimiteEFimDeFrase() {
        val texto = "Primeira frase curta. Segunda frase um pouco mais longa! Terceira frase final?"
        val blocos = NeuTtsWordMarks.fatiarParaStream(texto, limite = 35)
        assertTrue(blocos.size >= 3)
        assertTrue(blocos.all { it.length <= 35 })
        assertEquals("Primeira frase curta.", blocos.first())
    }

    @Test fun fatiarParaStreamIgnoraTextoVazio() {
        assertEquals(emptyList<String>(), NeuTtsWordMarks.fatiarParaStream("   \n\t "))
    }
}
