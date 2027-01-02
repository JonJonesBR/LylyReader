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

class ZonosModelManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `isReady exige ambos os arquivos preparados com tamanho positivo`() {
        val ctx = contextoComRaiz(temp.root)
        assertFalse(ZonosModelManager.isReady(ctx))
        assertEquals(0L, ZonosModelManager.tamanhoOcupado(ctx))

        val pasta = ZonosModelManager.pastaDoModelo(ctx).apply { mkdirs() }
        File(pasta, "decodificador.gguf").writeBytes(byteArrayOf(1, 2, 3))
        assertFalse(ZonosModelManager.isReady(ctx))

        File(pasta, "linguagem.gguf").createNewFile()
        assertFalse(ZonosModelManager.isReady(ctx))

        File(pasta, "linguagem.gguf").writeBytes(byteArrayOf(4, 5, 6, 7))
        assertTrue(ZonosModelManager.isReady(ctx))
        assertEquals(TAMANHO_ESPERADO_TESTE, ZonosModelManager.tamanhoOcupado(ctx))
    }

    @Test
    fun `delete remove toda a pasta do modelo e zera tamanho ocupado`() {
        val ctx = contextoComRaiz(temp.root)
        val pasta = ZonosModelManager.pastaDoModelo(ctx).apply { mkdirs() }
        File(pasta, "decodificador.gguf").writeBytes(byteArrayOf(1, 2))
        File(pasta, "linguagem.gguf").writeBytes(byteArrayOf(3, 4))
        assertTrue(ZonosModelManager.isReady(ctx))

        ZonosModelManager.delete(ctx)

        assertFalse(ZonosModelManager.isReady(ctx))
        assertEquals(0L, ZonosModelManager.tamanhoOcupado(ctx))
        assertFalse(File(temp.root, "zonos").exists())
    }

    @Test
    fun `bytesDoPacote soma os dois pesos da revisao fixada`() {
        assertEquals(BYTES_DECODIFICADOR + BYTES_LINGUAGEM, ZonosModelManager.bytesDoPacote)
    }

    private fun contextoComRaiz(raiz: File): Context = mockk<Context>().also {
        every { it.filesDir } returns raiz
    }

    private companion object {
        const val TAMANHO_ESPERADO_TESTE = 7L
        const val BYTES_DECODIFICADOR = 452_325_440L
        const val BYTES_LINGUAGEM = 663_150_624L
    }
}
