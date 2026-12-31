package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEdits
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.service.PlaybackProgressStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Posição, marcadores e destaques do usuário: um erro em migrar/remover é perda de dados. */
class DadosDoLivroTest {

    private lateinit var raiz: File
    private lateinit var ctx: Context
    private lateinit var antigo: String
    private lateinit var novo: String

    @Before
    fun setUp() {
        raiz = Files.createTempDirectory("dados_livro").toFile()
        ctx = PrefsEmMemoria.contexto(raiz)
        antigo = File(ctx.cacheDir, "entrada_1_livro.txt").apply { writeText("texto") }.absolutePath
        novo = File(ctx.filesDir, "livros/1/livro.txt").apply { parentFile!!.mkdirs(); writeText("texto") }.absolutePath
    }

    @After
    fun tearDown() {
        raiz.deleteRecursively()
    }

    private fun prefs() = ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE)

    @Test
    fun migrarLevaMarcadoresDestaquesRecentesEPosicaoParaOCaminhoNovo() {
        BookmarkStore.adicionar(ctx, antigo, "Cap. 1", 7)
        HighlightStore.adicionar(ctx, antigo, HighlightStore.NovoDestaque(3, 0..4, "nota"))
        RecentReadingsStore.record(ctx, antigo, "Livro")
        prefs().edit().putInt("reader_scroll_$antigo", 40).apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(listOf(7), BookmarkStore.listarPara(ctx, novo).map { it.indiceParagrafo })
        assertTrue(BookmarkStore.listarPara(ctx, antigo).isEmpty())
        assertEquals(listOf("nota"), HighlightStore.listarPara(ctx, novo).map { it.nota })
        assertTrue(HighlightStore.listarPara(ctx, antigo).isEmpty())
        assertEquals(listOf(novo), RecentReadingsStore.load(ctx).map { it.caminho })
        assertEquals(40, prefs().getInt("reader_scroll_$novo", -1))
    }

    @Test
    fun migrarNaoSobrescreveAPosicaoMaisAvancadaDoCaminhoNovo() {
        prefs().edit().putInt("reader_scroll_$antigo", 10).putInt("reader_scroll_$novo", 25).apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(25, prefs().getInt("reader_scroll_$novo", -1))
    }

    @Test
    fun migrarMantemOsMarcadoresQueOCaminhoNovoJaTinha() {
        BookmarkStore.adicionar(ctx, novo, "Já no novo", 2)
        BookmarkStore.adicionar(ctx, antigo, "Do antigo", 9)

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(listOf(2, 9), BookmarkStore.listarPara(ctx, novo).map { it.indiceParagrafo }.sorted())
    }

    @Test
    fun totalEVersaoSeguemAPosicaoDoCaminhoAntigoQueVence() {
        prefs().edit()
            .putInt("reader_scroll_$antigo", 38).putInt("reader_total_$antigo", 60)
            .putInt("reader_limpeza_versao_$antigo", 1)
            .putInt("reader_scroll_$novo", 25).putInt("reader_total_$novo", 90)
            .putInt("reader_limpeza_versao_$novo", 2)
            .apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(38, prefs().getInt("reader_scroll_$novo", -1))
        assertEquals(60, prefs().getInt("reader_total_$novo", -1))
        assertEquals(1, prefs().getInt("reader_limpeza_versao_$novo", -1))
    }

    @Test
    fun totalEVersaoDoCaminhoNovoFicamQuandoEleVence() {
        prefs().edit()
            .putInt("reader_scroll_$antigo", 10).putInt("reader_total_$antigo", 60)
            .putInt("reader_limpeza_versao_$antigo", 1)
            .putInt("reader_scroll_$novo", 25).putInt("reader_total_$novo", 90)
            .putInt("reader_limpeza_versao_$novo", 2)
            .apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(90, prefs().getInt("reader_total_$novo", -1))
        assertEquals(2, prefs().getInt("reader_limpeza_versao_$novo", -1))
    }

    @Test
    fun personagensCopiamASuaVersaoJuntoComOsArquivos() {
        val pasta = File(ctx.filesDir, "speaker_attribution")
        val paragrafos = listOf("Ana disse “oi”.")
        val edicoes = SpeakerEdits(aliases = emptyMap(), lines = mapOf((0 to 1) to "Ana"))
        SpeakerEditsStore(pasta).save(antigo, paragrafos, edicoes)
        prefs().edit().putInt("reader_personagens_versao_$antigo", 2).apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(2, prefs().getInt("reader_personagens_versao_$novo", -1))
        assertEquals("Ana", SpeakerEditsStore(pasta).load(novo, paragrafos).lines[0 to 1])
    }

    @Test
    fun personagensMistosFicamNaMenorVersao() {
        val pasta = File(ctx.filesDir, "speaker_attribution")
        val paragrafos = listOf("Ana disse “oi”.")
        // Caminho antigo: correção da IA na versão 1 (ausente = 1). Caminho novo: já tem correções na versão 2.
        SpeakerAiStore(pasta).save(antigo, paragrafos, SpeakerAiStore.State(mapOf((0 to 1) to "Ana"), setOf(0)))
        val correcoesDoNovo = SpeakerEdits(aliases = emptyMap(), lines = mapOf((0 to 1) to "Bia"))
        SpeakerEditsStore(pasta).save(novo, paragrafos, correcoesDoNovo)
        prefs().edit().putInt("reader_personagens_versao_$novo", 2).apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(1, prefs().getInt("reader_personagens_versao_$novo", -1))
        assertEquals(setOf(0), SpeakerAiStore(pasta).load(novo, paragrafos).doneParagraphs)
    }

    @Test
    fun migrarLevaADesativacaoDasVozesDosPersonagensParaOCaminhoNovo() {
        prefs().edit().putBoolean("reader_personagens_ativos_$antigo", false).apply()

        DadosDoLivro.migrar(ctx, antigo, novo)

        assertEquals(false, prefs().getBoolean("reader_personagens_ativos_$novo", true))
        assertTrue(prefs().contains("reader_personagens_ativos_$antigo"))
    }

    @Test
    fun removerApagaSoOsDadosDoLivroRemovido() {
        BookmarkStore.adicionar(ctx, antigo, "Cap. 1", 7)
        BookmarkStore.adicionar(ctx, novo, "Outro livro", 1)
        HighlightStore.adicionar(ctx, antigo, HighlightStore.NovoDestaque(3, 0..4))
        prefs().edit().putInt("reader_scroll_$antigo", 40).putInt("reader_scroll_$novo", 5).apply()

        DadosDoLivro.remover(ctx, antigo)

        assertTrue(BookmarkStore.listarPara(ctx, antigo).isEmpty())
        assertTrue(HighlightStore.listarPara(ctx, antigo).isEmpty())
        assertEquals(-1, prefs().getInt("reader_scroll_$antigo", -1))
        assertEquals(listOf(1), BookmarkStore.listarPara(ctx, novo).map { it.indiceParagrafo })
        assertEquals(5, prefs().getInt("reader_scroll_$novo", -1))
    }

    @Test
    fun removerPreservaMp3ProgressoDeAudioEHistoricoDeConcluidos() {
        val mp3 = File(ctx.filesDir, "audio/livro.mp3").apply {
            parentFile!!.mkdirs()
            writeText("mp3-sintetico")
        }
        LinkedBookStore.vincular(ctx, antigo, mp3.absolutePath)
        PlaybackProgressStore.save(ctx, mp3.absolutePath, 12_000, 60_000)
        StatsStore.registrarLivroConcluido(ctx, antigo)

        DadosDoLivro.remover(ctx, antigo)

        assertTrue(mp3.isFile)
        assertEquals(PlaybackProgressStore.Progress(12_000, 60_000), PlaybackProgressStore.load(ctx, mp3.absolutePath))
        assertEquals(1, StatsStore.totais(ctx).livrosConcluidos)
    }
}
