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

class KittenModelManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test fun isReadyTamanhoOcupadoEDeleteRespeitamArquivosDoPacote() {
        val ctx = mockk<Context>()
        every { ctx.filesDir } returns temp.root

        val pacote = KittenVozes.pacote(KittenVozes.PACOTE_PICO_PT)!!
        assertFalse(KittenModelManager.isReady(ctx, pacote.id))
        assertEquals(0L, KittenModelManager.tamanhoOcupado(ctx, pacote.id))

        val pasta = KittenModelManager.dir(ctx, pacote).apply { mkdirs() }
        for (nome in pacote.arquivos) {
            pasta.resolve(nome).writeText("ok")
        }

        assertTrue(KittenModelManager.isReady(ctx, pacote.id))
        assertTrue(KittenModelManager.tamanhoOcupado(ctx, pacote.id) > 0L)

        KittenModelManager.delete(ctx, pacote.id)
        assertFalse(KittenModelManager.isReady(ctx, pacote.id))
        assertEquals(0L, KittenModelManager.tamanhoOcupado(ctx, pacote.id))
    }
}
