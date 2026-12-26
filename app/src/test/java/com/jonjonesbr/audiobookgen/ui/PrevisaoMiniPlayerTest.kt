package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.CapituloAudio
import com.jonjonesbr.audiobookgen.domain.PlayerState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class, qualifiers = "pt")
class PrevisaoMiniPlayerTest {
    private lateinit var player: View
    private lateinit var campo: TextView
    private val tocando = PlayerState(isPlaying = true, duration = 1_860_000, currentPosition = 60_000, speed = 1.5f)

    @Before
    fun preparar() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val ctx = ContextThemeWrapper(app, R.style.AppTheme)
        player = LayoutInflater.from(ctx).inflate(R.layout.view_mini_player, null, false)
        campo = player.findViewById(R.id.miniPlayerRestante)
    }

    @Test
    fun mostraHorarioDuranteReproducaoEOmiteAoPausar() {
        val agora = LocalDate.of(2026, 12, 26).atTime(14, 0).atZone(ZoneId.systemDefault())
        val fim = Date.from(agora.plusMinutes(20).toInstant())
        val hora = DateFormat.getTimeFormat(player.context).format(fim)
        val estado = tocando.copy(temCapitulos = true, capitulos = listOf(CapituloAudio("A", 0, 105_000)))
        player.atualizarPrevisaoMiniPlayer(estado, agora.toInstant().toEpochMilli())
        assertEquals(View.VISIBLE, campo.visibility)
        val restante = "30 s até o fim do capítulo\n20 min até o fim do áudio"
        assertEquals("$restante · $hora", campo.text.toString())
        player.atualizarPrevisaoMiniPlayer(estado.copy(isPlaying = false))
        assertEquals(restante, campo.text.toString())
        player.atualizarPrevisaoMiniPlayer(estado.copy(erroMensagem = "erro"))
        assertEquals(View.GONE, campo.visibility)
    }

    @Test
    fun semCapitulosIncluiDataDoFimAoVirarOAno() {
        val agora = LocalDate.of(2026, 12, 31).atTime(23, 50).atZone(ZoneId.systemDefault())
        val fim = Date.from(agora.plusMinutes(20).toInstant())
        val data = DateFormat.getDateFormat(player.context).format(fim)
        val hora = DateFormat.getTimeFormat(player.context).format(fim)
        player.atualizarPrevisaoMiniPlayer(tocando, agora.toInstant().toEpochMilli())
        assertEquals("20 min até o fim do áudio · $data às $hora", campo.text.toString())
    }

    @Test
    fun mudaComVelocidadeESaltoAteOUltimoSegundo() {
        val pausado = tocando.copy(duration = 7_260_000, speed = 2f, isPlaying = false)
        player.atualizarPrevisaoMiniPlayer(pausado)
        assertEquals("1 h até o fim do áudio", campo.text.toString())
        player.atualizarPrevisaoMiniPlayer(pausado.copy(speed = 1.5f))
        assertEquals("1 h 20 min até o fim do áudio", campo.text.toString())
        player.atualizarPrevisaoMiniPlayer(pausado.copy(currentPosition = pausado.duration - 1))
        assertEquals("1 s até o fim do áudio", campo.text.toString())
    }
}
