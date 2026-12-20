package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.StatsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class StatisticsActivityAcessibilidadeTest {

    private lateinit var ctx: Context

    @Before
    fun limpar() {
        ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("audiobookgen_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun retornoAtualizaDadosEMantemSeteColunasComHierarquiaAcessivel() {
        ActivityScenario.launch(StatisticsActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                val grafico = act.findViewById<LinearLayout>(R.id.llGraficoDias)
                assertEquals(COLUNAS_GRAFICO, grafico.childCount)
                assertEquals("0", act.findViewById<TextView>(R.id.tvStatsMinutosLidos).text.toString())
                assertEquals("0", act.findViewById<TextView>(R.id.tvStatsMinutosOuvidos).text.toString())
            }

            scenario.moveToState(Lifecycle.State.STARTED)
            StatsStore.registrarMinutosLidos(ctx, MINUTOS_LIDOS_PRIMEIRO_RETORNO)
            scenario.moveToState(Lifecycle.State.RESUMED)

            scenario.moveToState(Lifecycle.State.STARTED)
            StatsStore.registrarMinutosOuvidos(ctx, MINUTOS_OUVIDOS_SEGUNDO_RETORNO)
            scenario.moveToState(Lifecycle.State.RESUMED)

            scenario.onActivity { act ->
                val grafico = act.findViewById<LinearLayout>(R.id.llGraficoDias)
                assertEquals(COLUNAS_GRAFICO, grafico.childCount)
                assertEquals("3", act.findViewById<TextView>(R.id.tvStatsMinutosLidos).text.toString())
                assertEquals("5", act.findViewById<TextView>(R.id.tvStatsMinutosOuvidos).text.toString())

                val hoje = grafico.getChildAt(COLUNAS_GRAFICO - 1)
                assertEquals("8", hoje.findViewById<TextView>(R.id.tvDiaMinutos).text.toString())
                assertTrue(hoje.isFocusable)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, hoje.importantForAccessibility)
                assertEquals(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    hoje.findViewById<View>(R.id.tvDiaMinutos).importantForAccessibility
                )
                assertEquals(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    hoje.findViewById<View>(R.id.containerBarraDia).importantForAccessibility
                )
                assertEquals(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    hoje.findViewById<View>(R.id.barraDia).importantForAccessibility
                )
                assertEquals(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    hoje.findViewById<View>(R.id.tvDiaLabel).importantForAccessibility
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun descricaoViradaDeMesEmIngles() {
        verificarDescricoes(
            locale = Locale.ENGLISH,
            zeroLidos = "0 minutes read",
            umLido = "1 minute read",
            doisLidos = "2 minutes read",
            zeroOuvidos = "0 minutes listened",
            umOuvido = "1 minute listened",
            doisOuvidos = "2 minutes listened"
        )
    }

    @Test
    @Config(qualifiers = "pt")
    fun descricaoViradaDeMesEmPortugues() {
        verificarDescricoes(
            locale = Locale("pt"),
            zeroLidos = "0 minutos lidos",
            umLido = "1 minuto lido",
            doisLidos = "2 minutos lidos",
            zeroOuvidos = "0 minutos ouvidos",
            umOuvido = "1 minuto ouvido",
            doisOuvidos = "2 minutos ouvidos"
        )
    }

    @Test
    @Config(qualifiers = "es")
    fun descricaoViradaDeMesEmEspanhol() {
        verificarDescricoes(
            locale = Locale("es"),
            zeroLidos = "0 minutos leídos",
            umLido = "1 minuto leído",
            doisLidos = "2 minutos leídos",
            zeroOuvidos = "0 minutos escuchados",
            umOuvido = "1 minuto escuchado",
            doisOuvidos = "2 minutos escuchados"
        )
    }

    @Suppress("LongParameterList")
    private fun verificarDescricoes(
        locale: Locale,
        zeroLidos: String,
        umLido: String,
        doisLidos: String,
        zeroOuvidos: String,
        umOuvido: String,
        doisOuvidos: String
    ) {
        val data = "2026-03-31"
        val dataEsperada = LocalDate.parse(data)
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))

        ActivityScenario.launch(StatisticsActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                assertEquals(
                    "$dataEsperada: $zeroLidos, $zeroOuvidos",
                    act.descricaoAcessivelDia(StatsStore.DiaStats(data, minutosOuvidos = 0, minutosLidos = 0))
                )
                assertEquals(
                    "$dataEsperada: $umLido, $umOuvido",
                    act.descricaoAcessivelDia(StatsStore.DiaStats(data, minutosOuvidos = 1, minutosLidos = 1))
                )
                assertEquals(
                    "$dataEsperada: $doisLidos, $doisOuvidos",
                    act.descricaoAcessivelDia(StatsStore.DiaStats(data, minutosOuvidos = 2, minutosLidos = 2))
                )
            }
        }
    }

    companion object {
        private const val COLUNAS_GRAFICO = 7
        private const val MINUTOS_LIDOS_PRIMEIRO_RETORNO = 3
        private const val MINUTOS_OUVIDOS_SEGUNDO_RETORNO = 5
    }
}
