package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTOS_ANTES = 3

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegistroDeEstatisticasTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun pausadoNaoGravaMasRenomeiaERestauraOHistorico() {
        StatsStore.registrarMinutosLidos(ctx, MINUTOS_ANTES)
        StatsStore.registrarLivroConcluido(ctx, "/antigo")
        AppPrefs(ctx).definirRegistroDeEstatisticas(false)

        StatsStore.registrarMinutosLidos(ctx, 1)
        StatsStore.registrarMinutosOuvidos(ctx, 1)
        StatsStore.registrarLivroConcluido(ctx, "/na-pausa")
        StatsStore.renomearLivroConcluido(ctx, "/antigo", "/novo")

        val totais = StatsStore.totais(ctx)
        assertEquals(MINUTOS_ANTES, totais.totalMinutosLidos)
        assertEquals(0, totais.totalMinutosOuvidos)
        assertEquals(1, totais.livrosConcluidos)
        assertTrue(StatsStore.paraJson(ctx).contains("novo"))

        StatsStore.importarMerge(ctx, """{"dias":[],"livrosConcluidos":["/do-backup"]}""")
        assertEquals(2, StatsStore.totais(ctx).livrosConcluidos)
    }

    @Test
    fun backupNaoLevaNemReligaAOpcao() {
        val prefs = AppPrefs(ctx)
        val backupAntigo = AppPrefsBackup.paraJson(prefs)
        assertFalse(backupAntigo.has("registrar_estatisticas"))
        prefs.definirRegistroDeEstatisticas(false)
        AppPrefsBackup.aplicar(prefs, backupAntigo)
        assertFalse(AppPrefs(ctx).registroDeEstatisticas.ligado)
    }

    @Test
    fun instanteSoMudaQuandoOValorMuda() {
        val prefs = AppPrefs(ctx)
        prefs.definirRegistroDeEstatisticas(true, agoraMs = 10L)
        assertEquals(0L, prefs.registroDeEstatisticas.mudouEmMs)
        prefs.definirRegistroDeEstatisticas(false, agoraMs = 20L)
        prefs.definirRegistroDeEstatisticas(false, agoraMs = 30L)
        assertEquals(20L, prefs.registroDeEstatisticas.mudouEmMs)
    }
}
