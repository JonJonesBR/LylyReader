package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class PhononModelManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `isReady e isProntoParaVoz validam arquivos por tamanho exato`() {
        val ctx = contextoComRaiz(temp.root)
        val vozMulti = PhononVozes.doPacote(PhononVozes.PACOTE_ID).first().voiceId
        assertFalse(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_ID))
        assertFalse(PhononModelManager.isProntoParaVoz(ctx, vozMulti))
        assertFalse(PhononModelManager.isProntoParaVoz(ctx, "phonon-inexistente"))
        assertEquals(0L, PhononModelManager.tamanhoOcupado(ctx, PhononVozes.PACOTE_ID))

        popularPacote(ctx, PhononVozes.PACOTE_ID)
        assertTrue(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_ID))
        assertTrue(PhononModelManager.isProntoParaVoz(ctx, vozMulti))
        assertEquals(
            PhononVozes.bytesDoPacote(PhononVozes.PACOTE_ID),
            PhononModelManager.tamanhoOcupado(ctx, PhononVozes.PACOTE_ID),
        )

        val primeiro = PhononVozes.arquivos(PhononVozes.PACOTE_ID).first()
        criarArquivoEsparso(File(PhononModelManager.pastaDoModelo(ctx, PhononVozes.PACOTE_ID), primeiro.caminho), 1L)
        assertFalse(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_ID))
    }

    @Test
    fun `delete de um pacote Phonon nao afeta o outro pacote`() {
        val ctx = contextoComRaiz(temp.root)
        val vozMulti = PhononVozes.doPacote(PhononVozes.PACOTE_ID).first().voiceId
        val vozPt = PhononVozes.doPacote(PhononVozes.PACOTE_PT).first().voiceId

        popularPacote(ctx, PhononVozes.PACOTE_ID)
        popularPacote(ctx, PhononVozes.PACOTE_PT)
        assertTrue(PhononModelManager.isProntoParaVoz(ctx, vozMulti))
        assertTrue(PhononModelManager.isProntoParaVoz(ctx, vozPt))

        PhononModelManager.delete(ctx, PhononVozes.PACOTE_ID)

        assertFalse(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_ID))
        assertEquals(0L, PhononModelManager.tamanhoOcupado(ctx, PhononVozes.PACOTE_ID))
        assertTrue(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_PT))
        assertTrue(PhononModelManager.isProntoParaVoz(ctx, vozPt))
        assertEquals(
            PhononVozes.bytesDoPacote(PhononVozes.PACOTE_PT),
            PhononModelManager.tamanhoOcupado(ctx, PhononVozes.PACOTE_PT),
        )

        PhononModelManager.delete(ctx, PhononVozes.PACOTE_PT)
        assertFalse(PhononModelManager.isReady(ctx, PhononVozes.PACOTE_PT))
        assertEquals(0L, PhononModelManager.tamanhoOcupado(ctx, PhononVozes.PACOTE_PT))
    }

    private fun contextoComRaiz(raiz: File): Context = mockk<Context>().also {
        every { it.filesDir } returns raiz
    }

    private fun popularPacote(ctx: Context, pacoteId: String) {
        val pasta = PhononModelManager.pastaDoModelo(ctx, pacoteId)
        for (item in PhononVozes.arquivos(pacoteId)) {
            criarArquivoEsparso(File(pasta, item.caminho), item.bytes)
        }
    }

    private fun criarArquivoEsparso(destino: File, tamanho: Long) {
        destino.parentFile?.mkdirs()
        RandomAccessFile(destino, "rw").use { it.setLength(tamanho) }
    }
}
