package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.ui.apoio.Capturas
import com.jonjonesbr.audiobookgen.ui.apoio.FONTE_AMPLIADA
import com.jonjonesbr.audiobookgen.ui.apoio.Gestos
import com.jonjonesbr.audiobookgen.ui.apoio.LivroNoAparelho
import com.jonjonesbr.audiobookgen.ui.apoio.RegrasDoLeitor
import com.jonjonesbr.audiobookgen.ui.apoio.definirFonteDoSistema
import com.jonjonesbr.audiobookgen.ui.apoio.esperarAte
import com.jonjonesbr.audiobookgen.ui.apoio.rolarListaComODedo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Percentual discreto na margem de baixo, na leitura silenciosa com as barras ocultas. */
@RunWith(AndroidJUnit4::class)
class ProgressoDiscretoNoAparelhoTest {

    @get:Rule
    val regras = RegrasDoLeitor()

    /** Vertical: começa em 0%, acompanha a rolagem sem cobrir o texto e some quando a barra volta. */
    @Test
    fun verticalAcompanhaARolagemESomeComABarra() {
        val contexto = InstrumentationRegistry.getInstrumentation().targetContext
        AppPrefs(contexto).readerRolagemHorizontal = false
        val scenario = abrirSoLer(contexto)

        esperarAte(scenario, "percentual à vista com a barra recolhida") { a -> naTela(a) }
        scenario.onActivity { a ->
            assertEquals(a.getString(R.string.progresso_leitura_sem_tempo, 0), indicador(a).text.toString())
            conferirForaDoTexto(a)
        }
        Capturas.capturar("progresso_1_vertical_inicio")

        rolarListaComODedo(scenario, 0.5f, paraBaixoNoTexto = true, cenario = "progresso_vertical")
        esperarAte(scenario, "percentual acompanha a rolagem") { a ->
            naTela(a) &&
                indicador(a).text.toString() != a.getString(R.string.progresso_leitura_sem_tempo, 0)
        }
        scenario.onActivity { a ->
            val naBarra = a.findViewById<TextView>(R.id.tvProgressoLeitura).text.toString()
            assertEquals(naBarra.substringBefore('%'), indicador(a).text.toString().substringBefore('%'))
        }

        val (x, y) = Gestos.centroDaView(scenario, R.id.btnMostrarBarras, "setinha de mostrar as barras")
        Gestos.toqueCurto(x.toFloat(), y.toFloat())
        esperarAte(scenario, "com a barra à vista o percentual e a faixa somem") { a ->
            indicador(a).visibility == View.GONE && margemDaLista(a) == 0
        }
    }

    /** Modo páginas, fonte ampliada e Sépia: o percentual cabe no respiro, e a lista não muda de tamanho. */
    @Test
    fun paginasNaoMudamDeTamanhoNemSaoCobertas() {
        val contexto = InstrumentationRegistry.getInstrumentation().targetContext
        AppPrefs(contexto).readerRolagemHorizontal = true
        AppPrefs(contexto).readerTema = TemaLeitura.SEPIA.ordinal
        regras.definirFonteDoSistema(FONTE_AMPLIADA)
        val scenario = abrirSoLer(contexto)

        esperarAte(scenario, "percentual à vista no modo páginas") { a -> naTela(a) }
        scenario.onActivity { a ->
            val lista = lista(a)
            assertEquals("no modo páginas a lista não ganha margem", 0, margemDaLista(a))
            val corte = checkNotNull(lista.paginacao).corte()
            assertTrue(
                "o percentual (topo ${indicador(a).top}) cobre a página (corte $corte)",
                lista.top + corte <= indicador(a).top,
            )
            assertEquals(paletaDoLeitor(TemaLeitura.SEPIA).suave, indicador(a).currentTextColor)
        }
        Capturas.capturar("progresso_2_paginas")
    }

    private fun abrirSoLer(contexto: Context): ActivityScenario<ReaderActivity> {
        // A regra grava SEMPRE: aqui as barras precisam recolher.
        AppPrefs(contexto).readerBarraDeCima = "TEMPO"
        val arquivo = LivroNoAparelho.gravarLivroNoCache()
        val intent = Intent(contexto, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)
        return regras.abrir(intent)
    }

    /** À vista e já posicionado, com a lista medida depois da última mudança. */
    private fun naTela(a: ReaderActivity): Boolean =
        indicador(a).isShown && indicador(a).height > 0 && !indicador(a).isLayoutRequested &&
            !lista(a).isLayoutRequested

    private fun indicador(a: ReaderActivity): TextView = a.findViewById(R.id.tvProgressoDiscreto)

    private fun lista(a: ReaderActivity): RecyclerViewParagrafos = a.findViewById(R.id.recyclerViewParagrafos)

    private fun margemDaLista(a: ReaderActivity): Int =
        (lista(a).layoutParams as ViewGroup.MarginLayoutParams).bottomMargin

    private fun conferirForaDoTexto(a: ReaderActivity) {
        assertTrue(
            "a lista (base ${lista(a).bottom}) passa por baixo do percentual (topo ${indicador(a).top})",
            lista(a).bottom <= indicador(a).top,
        )
    }
}
