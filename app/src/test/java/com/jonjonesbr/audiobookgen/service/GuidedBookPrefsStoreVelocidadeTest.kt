package com.jonjonesbr.audiobookgen.service

import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.PrefsEmMemoria
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Livros e velocidade por família de vozes: a passagem única para os padrões novos e a troca de voz. */
class GuidedBookPrefsStoreVelocidadeTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val piper = "piper-ptbr-cadu::main-pt"

    @Test
    fun `livros ja gravados passam uma vez para o padrao da familia da voz`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        ctx.getSharedPreferences("guided_book_prefs", 0).edit()
            .putString("/livros/a.epub", "$piper|kokoro|0.9")
            .putString("/livros/b.epub", "pocket-ptbr-rafael|pocket|1.3")
            .apply()

        assertEquals(0.8f, GuidedBookPrefsStore.load(ctx, "/livros/a.epub")?.speedMult ?: 0f, 1e-6f)
        assertEquals(0.85f, GuidedBookPrefsStore.load(ctx, "/livros/b.epub")?.speedMult ?: 0f, 1e-6f)
    }

    @Test
    fun `velocidade gravada depois da passagem fica`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        GuidedBookPrefsStore.save(ctx, "/livros/a.epub", piper, "kokoro", 1.25f)

        assertEquals(1.25f, GuidedBookPrefsStore.load(ctx, "/livros/a.epub")?.speedMult ?: 0f, 1e-6f)
        assertEquals(1.25f, GuidedBookPrefsStore.load(ctx, "/livros/a.epub")?.speedMult ?: 0f, 1e-6f)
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
