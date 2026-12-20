package com.jonjonesbr.audiobookgen.ui

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import com.google.android.material.tabs.TabLayout
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.domain.AbaBiblioteca
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class EstadoFiltroBibliotecaTest {

    @Before
    fun preparar() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, AudioPlayerService::class.java))
        AppPrefs(app).apply {
            onboardingDone = true
            ultimaChecagemAtualizacaoMs = System.currentTimeMillis()
        }
        BibliotecaStore.dir(app).deleteRecursively()
    }

    @Test
    fun salvaERestauraBundlePorNomeEstavelETag() {
        val original = EstadoFiltroBiblioteca(
            aba = AbaBiblioteca.FAVORITOS,
            colecao = "Ficção",
            buscando = true,
            consulta = "Duna",
        )
        val bundle = Bundle()
        original.salvarEm(bundle)
        assertEquals(original, EstadoFiltroBiblioteca.restaurarDe(bundle))
    }

    @Test
    fun colecaoRemovidaVoltaParaTodosSemApagarConsulta(): Unit = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val livro = criarLivro(app, "id-1", "Duna", favorito = true, colecao = "Ficção")
        assertTrue(BibliotecaStore.listar(app).any { it.id == livro.id })

        ActivityScenario.launch(MeusLivrosActivity::class.java).use { scenario ->
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                val idxColecao = (0 until tabs.tabCount).first { tabs.getTabAt(it)?.tag == "Ficção" }
                tabs.getTabAt(idxColecao)?.select()
                act.findViewById<EditText>(R.id.etBuscaBib).setText("Duna")
            }
            // Remove a coleção antes da recriação.
            BibliotecaStore.organizar(app, livro.id) { it.copy(colecao = null) }

            scenario.recreate()
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                assertEquals(AbaBiblioteca.TODOS.ordinal, tabs.selectedTabPosition)
                assertNull(tabs.getTabAt(tabs.selectedTabPosition)?.tag)
                val etBusca = act.findViewById<EditText>(R.id.etBuscaBib)
                assertEquals(View.VISIBLE, etBusca.visibility)
                assertEquals("Duna", etBusca.text.toString())
            }
        }
    }

    @Test
    fun recriacaoPreservaFavoritosEConsulta(): Unit = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        criarLivro(app, "id-fav", "Dom Casmurro", favorito = true, colecao = null)
        criarLivro(app, "id-outro", "Memórias Póstumas", favorito = false, colecao = null)

        ActivityScenario.launch(MeusLivrosActivity::class.java).use { scenario ->
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                tabs.getTabAt(AbaBiblioteca.FAVORITOS.ordinal)?.select()
                act.findViewById<EditText>(R.id.etBuscaBib).setText("Dom")
            }

            scenario.recreate()
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                assertEquals(AbaBiblioteca.FAVORITOS.ordinal, tabs.selectedTabPosition)
                val etBusca = act.findViewById<EditText>(R.id.etBuscaBib)
                assertEquals(View.VISIBLE, etBusca.visibility)
                assertEquals("Dom", etBusca.text.toString())
                assertEquals(View.GONE, act.findViewById<TextView>(R.id.tvTituloBib).visibility)
            }
        }
    }

    @Test
    fun recriacaoPreservaAbaDeColecaoEPesquisaSemResultados(): Unit = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        criarLivro(app, "id-scifi", "Fundação", favorito = false, colecao = "Sci-Fi")
        criarLivro(app, "id-drama", "Hamlet", favorito = false, colecao = "Teatro")

        ActivityScenario.launch(MeusLivrosActivity::class.java).use { scenario ->
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                val idxColecao = (0 until tabs.tabCount).first { tabs.getTabAt(it)?.tag == "Sci-Fi" }
                tabs.getTabAt(idxColecao)?.select()
                act.findViewById<EditText>(R.id.etBuscaBib).setText("Inexistente")
            }

            scenario.recreate()
            aguardarCarga(scenario)
            scenario.onActivity { act ->
                val tabs = act.findViewById<TabLayout>(R.id.tabsBib)
                assertEquals("Sci-Fi", tabs.getTabAt(tabs.selectedTabPosition)?.tag)
                val etBusca = act.findViewById<EditText>(R.id.etBuscaBib)
                assertEquals("Inexistente", etBusca.text.toString())
            }
        }
    }

    private suspend fun criarLivro(
        app: android.content.Context,
        id: String,
        titulo: String,
        favorito: Boolean,
        colecao: String?,
    ): LivroBiblioteca {
        val tmp = File(app.cacheDir, "$id.txt").apply { writeText("Conteúdo de $titulo") }
        val base = BibliotecaStore.importarDeUri(app, Uri.fromFile(tmp), "$titulo.txt")
        BibliotecaStore.organizar(app, base.id) {
            it.copy(titulo = titulo, favorito = favorito, colecao = colecao)
        }
        return BibliotecaStore.porId(app, base.id) ?: base
    }

    private fun aguardarCarga(scenario: ActivityScenario<MeusLivrosActivity>) {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        scenario.onActivity { shadowOf(Looper.getMainLooper()).idle() }
    }
}
