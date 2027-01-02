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

class PokkaModelManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `isReady e isProntoParaVoz exigem todos os arquivos com tamanho exato`() {
        val ctx = contextoComRaiz(temp.root)
        val vozMini = PokkaVozes.doPacote(PokkaVozes.PACOTE_MINI).first().voiceId
        assertFalse(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_MINI))
        assertFalse(PokkaModelManager.isProntoParaVoz(ctx, vozMini))
        assertFalse(PokkaModelManager.isReady(ctx, "pacote-inexistente"))
        assertFalse(PokkaModelManager.isProntoParaVoz(ctx, "voz-desconhecida"))

        val pasta = PokkaModelManager.pastaDoPacote(ctx, PokkaVozes.PACOTE_MINI)
        popularPacote(pasta, ARQUIVOS_MINI)
        assertTrue(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_MINI))
        assertTrue(PokkaModelManager.isProntoParaVoz(ctx, vozMini))
        assertEquals(
            PokkaModelManager.bytesDoPacote(PokkaVozes.PACOTE_MINI),
            PokkaModelManager.tamanhoOcupado(ctx, PokkaVozes.PACOTE_MINI),
        )

        // Um arquivo truncado invalida o pacote inteiro.
        criarArquivoEsparso(File(pasta, "config.json"), TAMANHO_TRUNCADO)
        assertFalse(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_MINI))
        assertFalse(PokkaModelManager.isProntoParaVoz(ctx, vozMini))
    }

    @Test
    fun `delete de um pacote preserva o outro pacote instalado`() {
        val ctx = contextoComRaiz(temp.root)
        val vozMini = PokkaVozes.doPacote(PokkaVozes.PACOTE_MINI).first().voiceId
        val voz421m = PokkaVozes.doPacote(PokkaVozes.PACOTE_421M).first().voiceId

        popularPacote(PokkaModelManager.pastaDoPacote(ctx, PokkaVozes.PACOTE_MINI), ARQUIVOS_MINI)
        popularPacote(PokkaModelManager.pastaDoPacote(ctx, PokkaVozes.PACOTE_421M), ARQUIVOS_421M)
        assertTrue(PokkaModelManager.isProntoParaVoz(ctx, vozMini))
        assertTrue(PokkaModelManager.isProntoParaVoz(ctx, voz421m))

        PokkaModelManager.delete(ctx, PokkaVozes.PACOTE_MINI)

        assertFalse(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_MINI))
        assertEquals(0L, PokkaModelManager.tamanhoOcupado(ctx, PokkaVozes.PACOTE_MINI))
        assertTrue(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_421M))
        assertTrue(PokkaModelManager.isProntoParaVoz(ctx, voz421m))
        assertEquals(
            PokkaModelManager.bytesDoPacote(PokkaVozes.PACOTE_421M),
            PokkaModelManager.tamanhoOcupado(ctx, PokkaVozes.PACOTE_421M),
        )

        PokkaModelManager.delete(ctx, PokkaVozes.PACOTE_421M)
        assertFalse(PokkaModelManager.isReady(ctx, PokkaVozes.PACOTE_421M))
        assertEquals(0L, PokkaModelManager.tamanhoOcupado(ctx, PokkaVozes.PACOTE_421M))
    }

    private fun contextoComRaiz(raiz: File): Context = mockk<Context>().also {
        every { it.filesDir } returns raiz
    }

    private fun popularPacote(pasta: File, arquivos: List<Pair<String, Long>>) {
        for ((caminho, bytes) in arquivos + ARQUIVOS_COMUNS) {
            criarArquivoEsparso(File(pasta, caminho), bytes)
        }
    }

    private fun criarArquivoEsparso(destino: File, tamanho: Long) {
        destino.parentFile?.mkdirs()
        RandomAccessFile(destino, "rw").use { it.setLength(tamanho) }
    }

    private companion object {
        const val TAMANHO_TRUNCADO = 10L
        val ARQUIVOS_COMUNS = listOf(
            "tokenizer-v5.json" to 961_201L,
            "assets/en_us.json.gz" to 1_347_651L,
            "assets/en_gb.json.gz" to 1_425_942L,
            "assets/en_pos.bin.gz" to 1_217_674L,
        )
        val ARQUIVOS_MINI = listOf(
            "config.json" to 1_687L,
            "model.safetensors" to 151_480_484L,
        )
        val ARQUIVOS_421M = listOf(
            "config.json" to 1_683L,
            "model.safetensors" to 486_576_568L,
        )
    }
}
