package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArquivosDaPreviaTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test
    fun preservaCadaFalaMesmoComReusoDoCaminhoELimpaSoOQueEhDaPrevia() {
        val cache = pasta.newFile("cache.wav")
        val temporario = pasta.newFile("preview_abcd1234.mp3")
        val arquivos = ArquivosDaPrevia(pasta.root)
        cache.writeText("Ana")
        val primeira = File(arquivos.reservar(cache.absolutePath))
        cache.writeText("Leo")
        val segunda = File(arquivos.reservar(cache.absolutePath))
        arquivos.registrarPython(temporario.absolutePath)
        assertEquals(temporario.absolutePath, arquivos.reservar(temporario.absolutePath))
        assertEquals("Ana", primeira.readText())
        assertEquals("Leo", segunda.readText())
        arquivos.limpar()
        assertFalse(primeira.exists())
        assertFalse(segunda.exists())
        assertFalse(temporario.exists())
        assertEquals("Leo", cache.readText())
    }

    @Test
    fun removeMp3MesmoQuandoCanceladoAntesDeReceberOResultado() {
        val arquivos = ArquivosDaPrevia(pasta.root)
        val temporario = pasta.newFile("preview_1234abcd.mp3")
        arquivos.registrarPython(temporario.absolutePath)
        arquivos.limpar()
        assertFalse(temporario.exists())
    }
}
