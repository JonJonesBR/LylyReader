package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.tts.KittenVozes
import com.jonjonesbr.audiobookgen.tts.ParadeeVozes
import com.jonjonesbr.audiobookgen.tts.PhononVozes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Velocidade padrão da leitura guiada por família de vozes, e a velocidade ajustada lembrada por família. */
class VelocidadePorVozTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private fun appPrefs() = AppPrefs(PrefsEmMemoria.contexto(pasta.root))

    private fun padrao(motor: String, voz: String?) = VelocidadePorVoz.padrao(motor, voz)

    @Test
    fun `cada familia comeca na velocidade que soa melhor nela`() {
        assertEquals(0.95f, padrao("onnx", "supertonic-f4-pt"), 1e-6f)
        assertEquals(0.95f, padrao("onnx", "supertonic-v3-f1"), 1e-6f)
        assertEquals(0.9f, padrao("kokoro", ParadeeVozes.todas.first().voiceId), 1e-6f)
        assertEquals(0.9f, padrao("kokoro", "tinyvoca-haple-f"), 1e-6f)
        assertEquals(0.9f, padrao("kokoro", "tinyvoca-semfence-m"), 1e-6f)
        assertEquals(1.0f, padrao("kokoro", "kitten-pico-pt-juliana"), 1e-6f)
        assertEquals(1.0f, padrao("kokoro", "kitten-nano-pt-juliana"), 1e-6f)
        assertEquals(0.8f, padrao("kokoro", "piper-ptbr-cadu::main-pt"), 1e-6f)
        assertEquals(0.85f, padrao("pocket", "pocket-ptbr-rafael"), 1e-6f)
        assertEquals(0.85f, padrao("phonon", PhononVozes.todas.first().voiceId), 1e-6f)
        assertEquals(0.85f, padrao("edge", "pt-BR-ThalitaMultilingualNeural"), 1e-6f)
        assertEquals(1.0f, padrao("zonos", "zonos3-pt-leonor"), 1e-6f)
        assertEquals(1.0f, padrao("pokka", "pokka-mini-pt-alice"), 1e-6f)
        assertEquals(1.0f, padrao("pokka", "pokka-421m-pt-alice"), 1e-6f)
    }

    @Test
    fun `vozes fora da tabela ficam em 0,9`() {
        assertEquals(0.9f, padrao("kokoro", "kokoro-pf-dora"), 1e-6f)
        assertEquals(0.9f, padrao("android", null), 1e-6f)
        assertEquals(0.9f, padrao("gemini", "Kore"), 1e-6f)
    }

    @Test
    fun `todas as vozes kitten comecam em 1x`() {
        KittenVozes.todas.forEach { voz ->
            assertEquals(voz.voiceId, 1.0f, padrao("kokoro", voz.voiceId), 1e-6f)
        }
    }

    @Test
    fun `sem nada gravado vale o padrao da familia`() {
        val prefs = appPrefs()

        assertEquals(0.8f, prefs.guidedSpeedMultPara("kokoro", "piper-ptbr-cadu::main-pt"), 1e-6f)
        assertEquals(0.95f, prefs.guidedSpeedMultPara("onnx", "supertonic-f4-pt"), 1e-6f)
    }

    @Test
    fun `a velocidade unica antiga nao muda os padroes novos`() {
        val ctx = PrefsEmMemoria.contexto(pasta.root)
        ctx.getSharedPreferences(AppPrefs.NAME, 0).edit().putFloat("guided_speed_mult", 1.1f).apply()

        assertEquals(0.85f, AppPrefs(ctx).guidedSpeedMultPara("pocket", "pocket-ptbr-rafael"), 1e-6f)
    }

    @Test
    fun `a velocidade ajustada fica so na familia da voz`() {
        val prefs = appPrefs()
        prefs.lembrarVelocidadeGuiada("kokoro", "piper-ptbr-cadu::main-pt", 0.9f)

        assertEquals(0.9f, prefs.guidedSpeedMultPara("kokoro", "piper-ptbr-faber::main-pt"), 1e-6f)
        assertEquals(1.0f, prefs.guidedSpeedMultPara("kokoro", "kitten-pico-pt-caio"), 1e-6f)
        assertEquals(1.0f, prefs.guidedSpeedMultPara("kokoro", "kitten-nano-pt-caio"), 1e-6f)
        assertEquals(mapOf(VelocidadePorVoz.PIPER to 0.9f), prefs.velocidadesGuiadasPorFamilia())
    }

    @Test
    fun `ajuste manual de pico nao altera o padrao de nano`() {
        val prefs = appPrefs()
        prefs.lembrarVelocidadeGuiada("kokoro", "kitten-pico-pt-caio", 0.9f)

        assertEquals(0.9f, prefs.guidedSpeedMultPara("kokoro", "kitten-pico-pt-juliana"), 1e-6f)
        assertEquals(1.0f, prefs.guidedSpeedMultPara("kokoro", "kitten-nano-pt-caio"), 1e-6f)
    }
}
