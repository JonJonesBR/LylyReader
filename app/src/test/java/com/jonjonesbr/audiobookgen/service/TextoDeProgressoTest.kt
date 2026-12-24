package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.ProgressoEstruturado
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en")
class TextoDeProgressoTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `primeira passada com falhas diz que serao refeitas automaticamente`() {
        val frase = TextoDeProgresso.frase(context, ProgressoEstruturado(pct = 18, etaSegundos = 168, falhas = 5))
        assertEquals("18% · about 2 min left · 5 parts will be redone automatically", frase)
    }

    @Test
    fun `uma falha usa o singular`() {
        val frase = TextoDeProgresso.frase(context, ProgressoEstruturado(pct = 18, etaSegundos = 168, falhas = 1))
        assertEquals("18% · about 2 min left · 1 part will be redone automatically", frase)
    }

    @Test
    fun `rodada de retry mostra o refazer com a tentativa e sem tempo nem falhas`() {
        val frase = TextoDeProgresso.frase(
            context,
            ProgressoEstruturado(pct = 40, etaSegundos = 100, falhas = 2, refazendo = 2, rodada = 1, rodadas = 3),
        )
        assertEquals("40% · Redoing 2 parts (attempt 1 of 3), please wait…", frase)
    }

    @Test
    fun `rodada de retry com um trecho usa o singular`() {
        val frase = TextoDeProgresso.frase(
            context,
            ProgressoEstruturado(pct = 40, etaSegundos = null, falhas = 0, refazendo = 1, rodada = 2, rodadas = 3),
        )
        assertEquals("40% · Redoing 1 part (attempt 2 of 3), please wait…", frase)
    }

    @Test
    fun `linha de retry vinda do Python vira a frase de refazer`() {
        val linhas = "@etapa capitulo n=2 total=4\n@progresso pct=60 refazendo=2 rodada=1 rodadas=3"
        assertEquals(
            "Chapter 2 of 4\n60% · Redoing 2 parts (attempt 1 of 3), please wait…",
            TextoDeProgresso.montar(context, linhas),
        )
    }

    @Test
    fun `etapa sem valores sai no idioma do app`() {
        assertEquals("Joining audio…", TextoDeProgresso.montar(context, "@etapa juntando"))
    }

    @Test
    fun `etapa desconhecida vira o texto generico e nunca o nome cru`() {
        assertEquals("Preparing…", TextoDeProgresso.montar(context, "@etapa nova_coisa x=1"))
    }

    @Test
    fun `retomada mostra quantos blocos ja estavam prontos`() {
        assertEquals(
            "Resuming: 3 of 10 blocks ready.",
            TextoDeProgresso.montar(context, "@etapa retomando prontos=3 total=10"),
        )
    }

    @Test
    fun `resumo com capitulos usa o plural certo`() {
        assertEquals(
            "EPUB · 3 chapters · 1200 words",
            TextoDeProgresso.montar(context, "@etapa resumo formato=EPUB capitulos=3 palavras=1200"),
        )
    }

    @Test
    fun `resumo sem capitulos mostra so formato e palavras`() {
        assertEquals(
            "PDF · 1 word",
            TextoDeProgresso.montar(context, "@etapa resumo formato=PDF palavras=1"),
        )
    }

    @Test
    fun `pronto mostra a duracao curta e o tamanho`() {
        assertEquals(
            "Done! 1:05 | 3.2 MB",
            TextoDeProgresso.montar(context, "@etapa pronto duracao_s=65 tamanho_mb=3.2"),
        )
    }

    @Test
    fun `linha comum passa como esta`() {
        assertEquals("texto comum", TextoDeProgresso.montar(context, "texto comum"))
    }

    @Test
    fun `conexao lenta acrescenta uma segunda linha na fase normal`() {
        val progresso = ProgressoEstruturado(pct = 18, etaSegundos = 168, falhas = 0, lenta = true)
        assertEquals(
            "18% · about 2 min left\nSlow connection: the conversion will take longer.",
            TextoDeProgresso.frase(context, progresso),
        )
    }

    @Test
    fun `conexao lenta tambem aparece nas rodadas de retry`() {
        val progresso = ProgressoEstruturado(
            pct = 40, etaSegundos = null, falhas = 0, refazendo = 2, rodada = 3, rodadas = 3, lenta = true,
        )
        assertEquals(
            "40% · Redoing 2 parts (attempt 3 of 3), please wait…\nSlow connection: the conversion will take longer.",
            TextoDeProgresso.frase(context, progresso),
        )
    }

    @Test
    fun `sem conexao lenta a frase segue em uma linha`() {
        val progresso = ProgressoEstruturado(pct = 18, etaSegundos = 168, falhas = 0, lenta = false)
        assertFalse(TextoDeProgresso.frase(context, progresso).contains("\n"))
    }
}
