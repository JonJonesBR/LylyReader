package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.domain.EstiloDeRitmo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Backup das prefs: o ExoPlayer saiu da leitura guiada (rb-13), e backups antigos com `player_engine`
 * ainda restauram.
 */
class AppPrefsBackupTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private fun prefs(raiz: File = pasta.root): Pair<AppPrefs, PrefsEmMemoria> {
        val ctx = PrefsEmMemoria.contexto(raiz)
        val gravado = ctx.getSharedPreferences(AppPrefs.NAME, 0) as PrefsEmMemoria
        return AppPrefs(ctx) to gravado
    }

    @Test
    fun `backup antigo com player_engine restaura sem erro`() {
        val (appPrefs, gravado) = prefs()
        val json = JSONObject()
            .put("player_engine", "exoplayer")
            .put("ritmo", 77)
            .put("guided_speed_mult", 1.25)

        AppPrefsBackup.aplicar(appPrefs, json)

        assertEquals(77, appPrefs.ritmo)
        assertEquals(1.25f, appPrefs.guidedSpeedMult, 1e-6f)
        assertFalse(gravado.contains("player_engine"))
    }

    @Test
    fun `backup novo nao exporta player_engine`() {
        val (appPrefs, _) = prefs()

        assertFalse(AppPrefsBackup.paraJson(appPrefs).has("player_engine"))
    }

    @Test
    fun `ida e volta mantem o ritmo`() {
        val (origem, _) = prefs()
        origem.ritmo = 77
        val json = AppPrefsBackup.paraJson(origem)

        val (destino, _) = prefs(File(pasta.root, "b"))
        AppPrefsBackup.aplicar(destino, json)

        assertEquals(77, destino.ritmo)
    }

    @Test
    fun `ida e volta mantem o player por AudioTrack`() {
        val (origem, _) = prefs()
        origem.playerAudioTrack = true
        val json = AppPrefsBackup.paraJson(origem)

        val (destino, _) = prefs(File(pasta.root, "c"))
        assertFalse(destino.playerAudioTrack)
        AppPrefsBackup.aplicar(destino, json)

        assertTrue(destino.playerAudioTrack)
    }

    @Test
    fun `backup exporta e restaura o estilo de ritmo`() {
        val (origem, _) = prefs()
        origem.estiloDeRitmo = EstiloDeRitmo.CALMA
        val json = AppPrefsBackup.paraJson(origem)
        assertEquals("calma", json.getString("estilo_ritmo"))

        val (destino, _) = prefs(File(pasta.root, "c"))
        AppPrefsBackup.aplicar(destino, json)

        assertEquals(EstiloDeRitmo.CALMA, destino.estiloDeRitmo)
    }

    @Test
    fun `backup antigo so com entonacao continua restaura Fluida`() {
        val (appPrefs, _) = prefs()
        val json = JSONObject().put("entonacao_continua", true)

        AppPrefsBackup.aplicar(appPrefs, json)

        assertEquals(EstiloDeRitmo.FLUIDA, appPrefs.estiloDeRitmo)
    }

    @Test
    fun `backup novo nao exporta destino de IA local`() {
        val (appPrefs, _) = prefs()
        appPrefs.iaProvedor = "custom"
        appPrefs.iaPersonalizadaUrl = "https://local.example.invalid/v1"
        appPrefs.iaPersonalizadaModelo = "modelo-local"
        appPrefs.geminiModeloAnalise = "gemini-2.5-flash"

        val json = AppPrefsBackup.paraJson(appPrefs)

        assertFalse(json.has("ia_provedor"))
        assertFalse(json.has("ia_personalizada_url"))
        assertFalse(json.has("ia_personalizada_modelo"))
        assertEquals("gemini-2.5-flash", json.getString("gemini_modelo_analise"))
    }

    @Test
    fun `restaurar backup legado preserva destino de IA local e aplica ajustes comuns`() {
        val (appPrefs, _) = prefs()
        appPrefs.iaProvedor = "custom"
        appPrefs.iaPersonalizadaUrl = "https://local.example.invalid/v1"
        appPrefs.iaPersonalizadaModelo = "modelo-local"
        appPrefs.geminiModeloAnalise = "modelo-antigo"

        val legado = JSONObject()
            .put("ia_provedor", "custom")
            .put("ia_personalizada_url", "https://externo.example.invalid/v1")
            .put("ia_personalizada_modelo", "modelo-externo")
            .put("gemini_modelo_analise", "gemini-2.5-flash")
            .put("ritmo", 85)

        AppPrefsBackup.aplicar(appPrefs, legado)
        AppPrefsBackup.aplicar(appPrefs, legado)

        assertEquals("custom", appPrefs.iaProvedor)
        assertEquals("https://local.example.invalid/v1", appPrefs.iaPersonalizadaUrl)
        assertEquals("modelo-local", appPrefs.iaPersonalizadaModelo)
        assertEquals("gemini-2.5-flash", appPrefs.geminiModeloAnalise)
        assertEquals(85, appPrefs.ritmo)
    }

    @Test
    fun `restaurar backup legado em instalacao limpa mantem destino de IA padrao`() {
        val (appPrefs, _) = prefs(File(pasta.root, "limpa"))
        val legado = JSONObject()
            .put("ia_provedor", "custom")
            .put("ia_personalizada_url", "https://externo.example.invalid/v1")
            .put("ia_personalizada_modelo", "modelo-externo")
            .put("ritmo", 90)

        AppPrefsBackup.aplicar(appPrefs, legado)

        assertEquals("gemini", appPrefs.iaProvedor)
        assertEquals("", appPrefs.iaPersonalizadaUrl)
        assertEquals("", appPrefs.iaPersonalizadaModelo)
        assertEquals(90, appPrefs.ritmo)
    }
}
