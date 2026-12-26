package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.StatsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class, qualifiers = "pt")
class MetaDiariaNaTelaTest {
    private lateinit var ctx: Context

    @Before
    fun limpar() {
        ctx = ApplicationProvider.getApplicationContext()
        AppPrefs(ctx).getPrefs().edit().clear().commit()
    }

    private fun abrir(tela: StatisticsActivity): AlertDialog {
        tela.findViewById<View>(R.id.btnMetaDiaria).performClick()
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun definir(dialogo: AlertDialog, minutos: String) {
        requireNotNull(dialogo.findViewById<EditText>(R.id.etMetaMinutos)).setText(minutos)
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    }

    @Test
    fun acompanhaEscutaMarcaHojeEAjustaComparacaoSemApagarMinutos() {
        StatsStore.registrarMinutosLidos(ctx, 9)
        ActivityScenario.launch(StatisticsActivity::class.java).use { cenario ->
            cenario.onActivity { tela ->
                assertEquals(View.GONE, tela.findViewById<View>(R.id.blocoMetaHoje).visibility)
                definir(abrir(tela), "10")
                assertEquals("Falta 1 minuto para atingir a meta.", tela.texto(R.id.tvMetaRestante))
                assertEquals(9, tela.findViewById<ProgressBar>(R.id.progressoMeta).progress)
            }
            cenario.recreate()
            StatsStore.registrarMinutosOuvidos(ctx, 3)
            shadowOf(Looper.getMainLooper()).idle()
            cenario.onActivity { tela ->
                assertEquals("Hoje · 12 de 10 min", tela.texto(R.id.tvMetaHoje))
                assertEquals("Meta diária atingida!", tela.texto(R.id.tvMetaRestante))
                assertEquals(10, tela.findViewById<ProgressBar>(R.id.progressoMeta).progress)
                assertEquals("Meta atual atingida em 1 de 7 dias", tela.texto(R.id.tvMetaSemana))
                val grafico = tela.findViewById<LinearLayout>(R.id.llGraficoDias)
                val hoje = grafico.getChildAt(grafico.childCount - 1)
                assertEquals(View.VISIBLE, hoje.findViewById<View>(R.id.iconeMetaAtingida).visibility)
                assertTrue(hoje.contentDescription.endsWith("Meta atingida."))
                definir(abrir(tela), "20")
                assertEquals("Meta atual atingida em 0 de 7 dias", tela.texto(R.id.tvMetaSemana))
                assertEquals("Faltam 8 minutos para atingir a meta.", tela.texto(R.id.tvMetaRestante))
                abrir(tela).getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(View.GONE, tela.findViewById<View>(R.id.tvMetaSemana).visibility)
                assertNull(AppPrefs(tela).metaDiaria)
                assertEquals("12", grafico.getChildAt(grafico.childCount - 1).texto(R.id.tvDiaMinutos))
            }
        }
    }

    @Test
    fun rejeitaEntradaInvalidaEPreservaRegistroPausado() {
        val prefs = AppPrefs(ctx)
        prefs.definirRegistroDeEstatisticas(false)
        ActivityScenario.launch(StatisticsActivity::class.java).use { cenario ->
            cenario.onActivity { tela ->
                assertEquals(View.VISIBLE, tela.findViewById<View>(R.id.tvMetaPausada).visibility)
                val dialogo = abrir(tela)
                definir(dialogo, "0")
                assertTrue(dialogo.isShowing)
                assertNotNull(dialogo.findViewById<EditText>(R.id.etMetaMinutos)?.error)
                assertNull(prefs.metaDiaria)
                definir(dialogo, "15")
                assertEquals(15, prefs.metaDiaria?.minutos)
                assertFalse(prefs.registroDeEstatisticas.ligado)
            }
        }
    }

    private fun StatisticsActivity.texto(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.texto(id: Int) = findViewById<TextView>(id).text.toString()
}
