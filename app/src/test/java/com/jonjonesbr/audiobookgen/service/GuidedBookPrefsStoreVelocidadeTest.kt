package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.PrefsEmMemoria
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Livros e velocidade por família de vozes: perfis anteriores, backups antigos e a troca de voz. */
class GuidedBookPrefsStoreVelocidadeTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val piper = "piper-ptbr-cadu::main-pt"

    private fun gravarLegado(ctx: android.content.Context, caminho: String, valor: String) {
        ctx.getSharedPreferences("guided_book_prefs", 0).edit().putString(caminho, valor).apply()
    }

    private fun velocidade(ctx: android.content.Context, caminho: String) =
        GuidedBookPrefsStore.load(ctx, caminho)?.speedMult ?: 0f

    @Test
    fun `livro antigo com a velocidade que o app gravava sozinho vai para o padrao da familia`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        gravarLegado(ctx, "/livros/a.epub", "$piper|kokoro|0.9")
        gravarLegado(ctx, "/livros/b.epub", "pocket-ptbr-rafael|pocket|0.85")

        assertEquals(0.8f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
        assertEquals(0.85f, velocidade(ctx, "/livros/b.epub"), 1e-6f)
    }

    @Test
    fun `livro antigo com a velocidade unica gravada tambem vai para o padrao da familia`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        ctx.getSharedPreferences(AppPrefs.NAME, 0).edit().putFloat("guided_speed_mult", 1.1f).apply()
        gravarLegado(ctx, "/livros/a.epub", "supertonic-f4-pt|onnx|1.1")

        assertEquals(0.95f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
    }

    @Test
    fun `velocidade escolhida para um livro antigo fica`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        gravarLegado(ctx, "/livros/a.epub", "pocket-ptbr-rafael|pocket|1.3")
        gravarLegado(ctx, "/livros/b.epub", "$piper|kokoro|0.85")

        assertEquals(1.3f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
        assertEquals(0.85f, velocidade(ctx, "/livros/b.epub"), 1e-6f)
    }

    @Test
    fun `perfil antigo vindo de um backup tambem passa para o padrao da familia`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        GuidedBookPrefsStore.load(ctx, "/livros/outro.epub")
        GuidedBookPrefsStore.importarMerge(ctx, mapOf("/livros/a.epub" to "kitten-nano-pt-caio|kokoro|0.9"))

        assertEquals(1.0f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
    }

    @Test
    fun `velocidade gravada agora fica, mesmo igual a um padrao antigo`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        GuidedBookPrefsStore.save(ctx, "/livros/a.epub", piper, "kokoro", 0.9f)

        assertEquals(0.9f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
        assertEquals(0.9f, velocidade(ctx, "/livros/a.epub"), 1e-6f)
    }

    @Test
    fun `trocar a voz pela mesma familia mantem a velocidade do livro`() {
        val appPrefs = AppPrefs(PrefsEmMemoria.contexto(pasta.root))
        val atual = GuidedBookPrefsStore.BookPrefs(piper, "kokoro", 1.1f)

        val velocidade = GuidedBookPrefsStore.velocidadeAoTrocarVoz(
            atual, "kokoro", "piper-ptbr-faber::main-pt", appPrefs
        )

        assertEquals(1.1f, velocidade, 1e-6f)
    }

    @Test
    fun `trocar a voz por outra familia vai para a velocidade dela`() {
        val appPrefs = AppPrefs(PrefsEmMemoria.contexto(pasta.root))
        val atual = GuidedBookPrefsStore.BookPrefs(piper, "kokoro", 1.1f)

        assertEquals(
            1.0f,
            GuidedBookPrefsStore.velocidadeAoTrocarVoz(atual, "kokoro", "kitten-nano-pt-caio", appPrefs),
            1e-6f
        )
        assertEquals(
            0.95f,
            GuidedBookPrefsStore.velocidadeAoTrocarVoz(null, "onnx", "supertonic-f4-pt", appPrefs),
            1e-6f
        )
    }
}
