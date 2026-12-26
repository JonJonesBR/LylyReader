package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.ui.corDaPalavraAtual
import com.jonjonesbr.audiobookgen.ui.corDoTrechoLido
import com.jonjonesbr.audiobookgen.ui.paletaDoLeitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorDestaqueGuiadaTest {

    @Test
    fun corPadraoRetornaNullEPreservaPaletaOriginalDosTemas() {
        for (tema in TemaLeitura.entries) {
            assertNull(derivarCoresDestaque(COR_DESTAQUE_PADRAO, tema))
            assertEquals(corDoTrechoLido(tema), corDoTrechoLido(tema, COR_DESTAQUE_PADRAO))
            assertEquals(corDaPalavraAtual(tema), corDaPalavraAtual(tema, COR_DESTAQUE_PADRAO))
            assertEquals(paletaDoLeitor(tema), paletaDoLeitor(tema, COR_DESTAQUE_PADRAO))
        }
    }

    @Test
    fun normalizarMantemZeroETornaCorPersonalizadaOpaca() {
        assertEquals(COR_DESTAQUE_PADRAO, normalizarCorDestaque(0))
        assertEquals(0xFF12AB34.toInt(), normalizarCorDestaque(0x5512AB34))
        assertEquals(CorDestaquePredefinida.AMARELO, CorDestaquePredefinida.porCor(0x88E5B422.toInt()))
        assertNull(CorDestaquePredefinida.porCor(0xFF123456.toInt()))
    }

    @Test
    fun corPersonalizadaGeraQuatroCamadasDistintasEmTodosOsTemas() {
        for (cor in listOf(
            CorDestaquePredefinida.AMARELO.corArgb,
            CorDestaquePredefinida.VERDE.corArgb,
            CorDestaquePredefinida.AZUL.corArgb,
            CorDestaquePredefinida.ROSA.corArgb,
            0xFF20C997.toInt()
        )) {
            for (tema in TemaLeitura.entries) {
                val derivadas = derivarCoresDestaque(cor, tema)
                assertNotNull(derivadas)
                assertNotEquals(derivadas!!.fundoParagrafo, derivadas.barraLateral)
                assertNotEquals(derivadas.trechoLido, derivadas.palavraAtual)
                assertEquals(0xB3, derivadas.trechoLido ushr 24)
                assertEquals(0xDD, derivadas.palavraAtual ushr 24)
                assertEquals(derivadas.fundoParagrafo, paletaDoLeitor(tema, cor).sync)
                assertEquals(derivadas.barraLateral, paletaDoLeitor(tema, cor).barraSync)
            }
        }
    }

    @Test
    fun corClaraNoTemaEscuroMantemFundoEscuroParaLegibilidadeDoTexto() {
        val amareloNoEscuro = derivarCoresDestaque(0xFFFFFF00.toInt(), TemaLeitura.ESCURO)!!
        val r = (amareloNoEscuro.fundoParagrafo ushr 16) and 0xFF
        val g = (amareloNoEscuro.fundoParagrafo ushr 8) and 0xFF
        val b = amareloNoEscuro.fundoParagrafo and 0xFF
        // Misturado com o fundo escuro (#1A1A1A), nenhum canal ultrapassa 100 — texto claro segue legível.
        assertTrue("fundo muito claro no tema escuro: r=$r g=$g b=$b", maxOf(r, g, b) < 100)
    }

    @Test
    fun perfilDeAparenciaPreservaERestauraCorDestaque() {
        val estado = ReaderUiState(
            tema = TemaLeitura.SEPIA,
            corDestaque = CorDestaquePredefinida.VERDE.corArgb
        )
        val json = estado.salvarAparencia()
        val restaurado = ReaderUiState().comAparencia(json)
        assertEquals(CorDestaquePredefinida.VERDE.corArgb, restaurado.corDestaque)
        assertEquals(CorDestaquePredefinida.VERDE.corArgb, restaurado.tipografia.corDestaque)
    }

    @Test
    fun perfilDeAparenciaAntigoSemCorDestaqueVoltaAoPadrao() {
        val jsonAntigo = """{"tema":"CLARO","fonte":"PADRAO","tamanho":16,"linhas":1.5,""" +
            """"letras":0,"paragrafos":0,"margem":1,"alinhamento":"ESQUERDA"}"""
        val restaurado = ReaderUiState(corDestaque = CorDestaquePredefinida.AZUL.corArgb).comAparencia(jsonAntigo)
        assertEquals(COR_DESTAQUE_PADRAO, restaurado.corDestaque)
    }
}
