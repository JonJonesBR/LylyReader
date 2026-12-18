package com.jonjonesbr.audiobookgen.ui

import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.descendants
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.NarracaoV3
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
@Suppress("MagicNumber")
class DialogoNarracaoV3Test {
    @Test fun editaPausaTrocaModoECancelaSemPerderValores() {
        val tela = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val activity = tela.get()
        activity.setTheme(R.style.AppTheme)
        val prefs = AppPrefs(activity)
        fun abrir(): AlertDialog {
            DialogoNarracaoV3(activity).abrir()
            return ShadowDialog.getLatestDialog() as AlertDialog
        }
        val dialogo = abrir()
        val itens = (dialogo.window!!.decorView as ViewGroup).descendants.toList()
        val barras = itens.filterIsInstance<SeekBar>()
        assertEquals(listOf(120, 280), barras.map { it.progress })
        barras.first().progress = 85
        barras.last().progress = 40
        itens.filterIsInstance<RadioButton>().last().performClick()
        assertEquals(View.GONE, (barras.first().parent as View).visibility)
        dialogo.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(NarracaoV3(false, 85, 40), prefs.narracaoV3)
        val outro = abrir()
        (outro.window!!.decorView as ViewGroup).descendants.filterIsInstance<RadioButton>().first().performClick()
        outro.cancel()
        assertEquals(NarracaoV3(false, 85, 40), prefs.narracaoV3)
        tela.pause().stop().destroy()
    }
}
