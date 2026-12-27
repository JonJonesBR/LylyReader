package com.jonjonesbr.audiobookgen.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.ui.LeitorTesteApplication
import com.jonjonesbr.audiobookgen.util.PlayerStateHolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class PreviaDaConversaoTest {
    private lateinit var contexto: Context
    private lateinit var arquivo: File
    private val id = UUID.randomUUID()
    private val previa = "previa_$id.mp3"
    private val copia = "content://audio/$id"
    private val caminho get() = arquivo.absolutePath

    @Before
    fun preparar() {
        contexto = ApplicationProvider.getApplicationContext()
        arquivo = File(contexto.cacheDir, "$id.mp3").apply { writeText("audio") }
        PreviaDaConversao.iniciar(id)
        assertTrue(PreviaDaConversao.registrar(contexto, id, previa))
        PlaybackProgressStore.save(contexto, previa, 30_000, 60_000)
    }

    @After
    fun limpar() {
        PreviaDaConversao.encerrar(id)
        PlayerStateHolder.update(PlayerState())
        arquivo.delete()
    }

    private fun concluir(duracao: Long? = 120_000L) {
        PreviaDaConversao.encerrar(id)
        PreviaDaConversao.concluir(contexto, id, arquivo, copia) { duracao }
    }

    @Test
    fun previaPausadaUsaPosicaoAtualESoAplicaAEscolhaUmaVez() {
        concluir()
        PlayerStateHolder.update(PlayerState(caminho = previa, currentPosition = 42_000, duration = 60_000))
        val ponto = requireNotNull(PreviaDaConversao.ponto(contexto, copia))
        assertEquals(42_000, ponto.ms)
        assertEquals(42_000L, PreviaDaConversao.escolher(contexto, copia, ponto, continuar = true))
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
        assertNull(PlaybackProgressStore.load(contexto, copia))
    }

    @Test
    fun aoTerminarUsaDuracaoSalvaMesmoComMostradorZerado() {
        concluir()
        PlaybackProgressStore.save(contexto, previa, 60_000, 60_000)
        PlayerStateHolder.update(PlayerState(caminho = previa, duration = 60_000))
        assertEquals(60_000, PreviaDaConversao.ponto(contexto, caminho)?.ms)
        concluir(60_000L)
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
    }

    @Test
    fun iniciarDoComecoNaoPassaPosicaoNemOfereceDeNovo() {
        concluir()
        val ponto = requireNotNull(PreviaDaConversao.ponto(contexto, caminho))
        assertNull(PreviaDaConversao.escolher(contexto, caminho, ponto, continuar = false))
        assertNull(PreviaDaConversao.ponto(contexto, copia))
    }

    @Test
    fun respeitaProgressoDoFinalMesmoSeMudarDuranteODialogo() {
        concluir()
        val ponto = requireNotNull(PreviaDaConversao.ponto(contexto, caminho))
        PlaybackProgressStore.save(contexto, copia, 10_000, 120_000)
        assertNull(PreviaDaConversao.escolher(contexto, caminho, ponto, continuar = true))
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
        assertEquals(10_000, PlaybackProgressStore.load(contexto, copia)?.positionMs)
    }

    @Test
    fun downloadsETelaDeAudiobooksUsamAMesmaLinhaDoMediaStore() {
        val download = "content://media/external/downloads/17"
        val aba = "content://media/external/audio/media/17"
        PreviaDaConversao.encerrar(id)
        PreviaDaConversao.concluir(contexto, id, arquivo, download) { 120_000L }
        assertEquals(30_000, PreviaDaConversao.ponto(contexto, aba)?.ms)
        assertNull(PreviaDaConversao.ponto(contexto, "content://media/external/audio/media/18"))
        PlaybackProgressStore.save(contexto, aba, 20_000, 120_000)
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
    }

    @Test
    fun recusaOutraConversaoMesmoSeReutilizarCaminho() {
        concluir()
        assertFalse(PreviaDaConversao.registrar(contexto, id, previa))
        PreviaDaConversao.concluir(contexto, UUID.randomUUID(), arquivo, copia) { 120_000L }
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
    }

    @Test
    fun recusaDuracaoDesconhecidaOutroLivroEArquivoSubstituido() {
        concluir(null)
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
        concluir()
        assertNull(PreviaDaConversao.ponto(contexto, "outro.mp3"))
        arquivo.appendText("novo")
        assertNull(PreviaDaConversao.ponto(contexto, caminho))
    }
}
