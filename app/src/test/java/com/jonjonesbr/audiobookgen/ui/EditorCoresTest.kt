package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.descendants
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Camada
import com.jonjonesbr.audiobookgen.domain.CoresApp
import com.jonjonesbr.audiobookgen.domain.CoresLeitura
import com.jonjonesbr.audiobookgen.domain.EstiloGrifo
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.TomApp
import com.jonjonesbr.audiobookgen.util.aplicarTons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EditorCoresTest {
    @Test
    fun trocaMenuSemMudarFundoEAbrePrevia() {
        val tela = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        tela.setTheme(R.style.AppTheme)
        val fundo = tela.getColor(R.color.color_background)
        val menu = tela.getColor(R.color.color_surface)
        tela.theme.aplicarTons(CoresApp(menus = TomApp.AZUL))
        assertEquals(fundo, tela.getColor(R.color.color_background))
        assertNotEquals(menu, tela.getColor(R.color.color_surface))
        EditorCoresApp(tela).abrir()
        (ShadowDialog.getLatestDialog() as AlertDialog).dismiss()
    }

    @Test
    fun aceitaHexExatoMantendoAlfaERecusaValorIncompleto() {
        val tela = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        tela.setTheme(R.style.AppTheme)
        var resultado: Int? = null
        SeletorHex(tela, 0x43000000, true) { cor ->
            val cores = CoresLeitura(estilo = EstiloGrifo.CONTORNO).comCor(Camada.PALAVRA, cor)
            Grifo(TemaLeitura.ESCURO, personalizadas = cores)
        }.abrir(R.string.cores_palavra) { resultado = it }
        val dialogo = ShadowDialog.getLatestDialog() as AlertDialog
        val raiz = requireNotNull(dialogo.findViewById<android.view.ViewGroup>(android.R.id.content))
        val campo = raiz.descendants.filterIsInstance<EditText>().single()
        val aceitar = dialogo.getButton(AlertDialog.BUTTON_POSITIVE)
        campo.setText("1234")
        assertFalse(aceitar.isEnabled)
        campo.setText("#123456")
        aceitar.performClick()
        assertEquals(0x43123456, resultado)
    }
}
