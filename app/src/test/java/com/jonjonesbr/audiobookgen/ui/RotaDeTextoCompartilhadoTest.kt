package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class RotaDeTextoCompartilhadoTest {
    private val link = "https://exemplo.com/livro.epub"

    private fun enviar() = Intent(Intent.ACTION_SEND).setType("text/plain")

    private fun proximaTela(intent: Intent): Intent? {
        val activity = Robolectric.buildActivity(MainActivity::class.java, intent).setup().get()
        return shadowOf(activity).nextStartedActivity
    }

    @Test
    fun linkAbreABibliotecaComOEnderecoPreenchido() {
        val tela = proximaTela(enviar().putExtra(Intent.EXTRA_TEXT, link))
        assertEquals(MeusLivrosActivity::class.java.name, tela?.component?.className)
        assertEquals(link, tela?.getStringExtra(EXTRA_LINK_COMPARTILHADO))
    }

    @Test
    fun rotaComAnexoIgnoraTexto() {
        val intent = enviar()
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://teste.lyly/arquivo.epub"))
            .putExtra(Intent.EXTRA_TEXT, link)
        assertNull(proximaTela(intent)?.getStringExtra(EXTRA_LINK_COMPARTILHADO))
    }

    @Test
    fun textoVazioAbreABiblioteca() {
        val tela = proximaTela(enviar().putExtra(Intent.EXTRA_TEXT, "  "))
        assertEquals(MeusLivrosActivity::class.java.name, tela?.component?.className)
        assertNull(tela?.getStringExtra(EXTRA_LINK_COMPARTILHADO))
    }

    @Test
    fun reabrirPelosRecentesNaoImportaDeNovo() {
        val intent = enviar().putExtra(Intent.EXTRA_TEXT, "Era uma vez")
        assertTrue(EntradaCompartilhada.veioNo(intent))
        assertFalse(EntradaCompartilhada.veioNo(intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }
}
