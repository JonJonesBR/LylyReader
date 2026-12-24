package com.jonjonesbr.audiobookgen.service

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.UltimoAudiobook
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

private const val START_ID_TESTE = 3

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioPlayerServiceRetomadaTest {

    private lateinit var controlador: ServiceController<AudioPlayerService>
    private val servico get() = controlador.get()

    @Before
    fun criarServico() {
        controlador = Robolectric.buildService(AudioPlayerService::class.java).create()
    }

    @After
    fun destruirServico() {
        controlador.destroy()
    }

    @Test
    fun iniciarSemCaminhoEntraEmPrimeiroPlanoEEncerra() {
        servico.onStartCommand(Intent(AudioPlayerService.ACTION_INICIAR), 0, START_ID_TESTE)

        assertEquals(PlayerNotificationManager.NOTIF_PLAYER_ID, shadowOf(servico).lastForegroundNotificationId)
        assertTrue(shadowOf(servico).isStoppedBySelf)
    }

    @Test
    fun playDoFoneSemNadaParaRetomarEncerraSemNotificacao() {
        apertarPlayNoFone()

        assertEncerrouSemNotificacao()
    }

    @Test
    fun playDoFoneComArquivoApagadoEncerraEGuardaOUltimo() {
        val prefs = AppPrefs(servico)
        val apagado = UltimoAudiobook("${servico.filesDir}/apagado.mp3", "Apagado")
        prefs.ultimoAudiobook = apagado

        apertarPlayNoFone()

        assertEncerrouSemNotificacao()
        assertEquals(apagado, prefs.ultimoAudiobook)
        prefs.ultimoAudiobook = null
        assertNull(prefs.ultimoAudiobook)
    }

    private fun apertarPlayNoFone() {
        val tecla = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, tecla)
        servico.onStartCommand(intent, 0, START_ID_TESTE)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun assertEncerrouSemNotificacao() {
        val notificacoes = servico.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(shadowOf(servico).isStoppedBySelf)
        assertEquals(0, shadowOf(notificacoes).size())
    }
}
