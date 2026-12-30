package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.TrechoAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TextoEmDiscoTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test fun preservaTextoAntigoEComprimeLivroGrande() {
        val arquivo = pasta.newFile()
        val antigo = """{"p":[["coração",0,0]]}"""
        arquivo.writeText(antigo)
        assertEquals(antigo, arquivo.lerTextoCompacto { it.readText() })
        val longo = "Capítulo um. Choveu em São Paulo. ".repeat(2000)
        arquivo.gravarTextoCompacto(longo.length) { it.write(longo) }
        assertTrue(arquivo.length() < longo.length)
        assertEquals(longo, arquivo.lerTextoCompacto { it.readText() })
        val bytes = arquivo.readBytes()
        arquivo.writeBytes(bytes.copyOf(bytes.size - 5))
        assertTrue(runCatching { arquivo.lerTextoCompacto { it.readText() } }.isFailure)
    }

    @Test fun leAmostraDoCacheCompactado() {
        val ctx = RuntimeEnvironment.getApplication()
        val livro = pasta.newFile("livro.txt").apply { writeText("teste") }
        val chave = CacheDeTextoDoLivro.chaveBruto(ctx, livro.path)
        assertEquals(chave, CacheDeTextoDoLivro.chaveBruto(ctx, livro.path))
        val longo = "Amanhã o dia começa cedo. ".repeat(2000)
        val texto = TextoExtraido(emptyList(), listOf(Paragrafo(longo, 0, 0)), longo.length)
        CacheDeTextoDoLivro.gravar(ctx, chave, texto)
        assertEquals(texto, CacheDeTextoDoLivro.ler(ctx, chave))
        val amostra = CacheDeTextoDoLivro.amostraBruta(ctx, livro.path).orEmpty()
        assertTrue(amostra.isNotBlank() && amostra.length < longo.length && longo.startsWith(amostra))
    }

    @Test fun trechosDeJsonIgnoraLixo() {
        val ctx = RuntimeEnvironment.getApplication()
        fun carregar(json: String?): List<TrechoAudio> {
            SincroniaAudioStore.salvarJson(ctx, "livro.mp3", json)
            return SincroniaAudioStore.carregar(ctx, "livro.mp3")
        }
        val valido = """{"inicio_ms":10,"texto":"Olá mundo","extra":[1,2]}"""
        val misto = """
            [null,$valido,{"inicio_ms":-1,"texto":"x"},{"texto":"sem início"},{"inicio_ms":{},"texto":"a"}]
        """.trimIndent()
        assertEquals(listOf(TrechoAudio(10, "Olá mundo")), carregar(misto))
        val muitos = List(1500) { valido }.joinToString(",", "[", "]")
        assertEquals(List(1500) { TrechoAudio(10, "Olá mundo") }, carregar(muitos))
        assertEquals(emptyList<TrechoAudio>(), carregar("não é json"))
        assertEquals(emptyList<TrechoAudio>(), carregar(null))
    }
}
