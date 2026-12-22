package com.jonjonesbr.audiobookgen.ui

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Comparacao
import com.jonjonesbr.audiobookgen.domain.posicaoDoRitmo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

/** Tela mínima com o seletor de vozes de um livro; conta as prévias pedidas. */
class TelaDeTesteDoComparador : AppCompatActivity() {
    lateinit var seletor: VoiceSelectionDelegate
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        seletor = VoiceSelectionDelegate(
            activity = this,
            onVoiceSelected = {},
            onVoicePreview = { _, _ -> previas++ },
            onVoiceStop = {},
            obterVozAtualId = { "" },
        ).paraLivro { null }.comTrecho { VISIVEL }
    }

    companion object {
        const val VISIVEL = "Trecho visível."
        var previas = 0
    }
}

/** "Comparar vozes" a partir de uma seleção de texto: revisão, campo vazio, giro e reabertura. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class ComparadorDeVozesDaSelecaoTest {

    private companion object {
        const val MARCADO = "Trecho marcado."
        const val TENTATIVAS = 500
        const val PASSO_MS = 20L
    }

    @Before
    fun zerarPrevias() {
        TelaDeTesteDoComparador.previas = 0
    }

    @Test
    fun selecaoAbreRevisaoEGiroMantemOTrechoSemReabrir() {
        val controle = Robolectric.buildActivity(TelaDeTesteDoComparador::class.java).setup()
        controle.get().seletor.abrirSeletorVozes(MARCADO)
        esperar { revisaoAberta() != null }

        val revisao = checkNotNull(revisaoAberta())
        val campo = checkNotNull(campoDe(revisao.window!!.decorView))
        assertEquals(MARCADO, campo.text.toString())
        assertEquals(0, TelaDeTesteDoComparador.previas)

        // Campo vazio não fecha a revisão.
        campo.setText("")
        revisao.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        ocioso()
        assertTrue(revisao.isShowing)
        assertNotNull(campo.error)

        controle.recreate()
        esperar { folha(controle)?.view != null }
        ocioso()
        assertEquals(MARCADO, folha(controle)?.comparador?.trecho)
        assertNull("o giro reabriu a revisão", revisaoAberta())
        assertEquals(0, TelaDeTesteDoComparador.previas)
    }

    @Test
    fun reabrirSemSelecaoNaoTrazOTrechoAnterior() {
        val controle = Robolectric.buildActivity(TelaDeTesteDoComparador::class.java).setup()
        controle.get().seletor.abrirSeletorVozes(MARCADO)
        esperar { revisaoAberta() != null }
        checkNotNull(revisaoAberta()).dismiss()
        val primeira = checkNotNull(folha(controle))
        primeira.dismiss()
        esperar { folha(controle) == null }

        controle.get().seletor.abrirSeletorVozes()
        esperar { folha(controle)?.view != null }
        ocioso()
        val nova = checkNotNull(folha(controle))
        assertNull(nova.comparador.trecho)
        assertEquals(TelaDeTesteDoComparador.VISIVEL, nova.requireArguments().getString(TRECHO_INICIAL))
        assertNull(revisaoAberta())
    }

    @Test
    fun ritmoEscolhidoVaiNoPedidoSobreviveAEdicaoEGiroEReaberturaVoltaACem() {
        val controle = Robolectric.buildActivity(TelaDeTesteDoComparador::class.java).setup()
        controle.get().seletor.abrirSeletorVozes(MARCADO)
        esperar { revisaoAberta() != null }
        confirmarCom(ritmo = 120)
        assertEquals(Comparacao(MARCADO, 120), controle.get().comparacaoAtual())

        // Editar de novo traz o ritmo fixado; cancelar não muda nada.
        botaoComparar(controle).performClick()
        ocioso()
        val edicao = checkNotNull(revisaoAberta())
        assertEquals(posicaoDoRitmo(120), barraDe(edicao).progress)
        barraDe(edicao).progress = posicaoDoRitmo(150)
        edicao.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        ocioso()
        assertEquals(Comparacao(MARCADO, 120), controle.get().comparacaoAtual())
        assertTrue(botaoComparar(controle).text.contains("120%"))

        controle.recreate()
        esperar { folha(controle)?.view != null }
        ocioso()
        assertEquals(Comparacao(MARCADO, 120), controle.get().comparacaoAtual())

        checkNotNull(folha(controle)).dismiss()
        esperar { folha(controle) == null }
        controle.get().seletor.abrirSeletorVozes()
        esperar { folha(controle)?.view != null }
        ocioso()
        assertNull(controle.get().comparacaoAtual())
        botaoComparar(controle).performClick()
        ocioso()
        assertEquals(posicaoDoRitmo(100), barraDe(checkNotNull(revisaoAberta())).progress)
    }

    private fun confirmarCom(ritmo: Int) {
        val revisao = checkNotNull(revisaoAberta())
        barraDe(revisao).progress = posicaoDoRitmo(ritmo)
        revisao.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        ocioso()
    }

    private fun barraDe(dialogo: AlertDialog): SeekBar =
        checkNotNull(dialogo.findViewById<SeekBar>(R.id.sbRitmoComparacao))

    private fun botaoComparar(controle: ActivityController<TelaDeTesteDoComparador>): Button =
        checkNotNull(folha(controle)?.view).findViewById(R.id.btnCompararVozes)

    private fun folha(controle: ActivityController<TelaDeTesteDoComparador>): VoiceBottomSheet? =
        controle.get().supportFragmentManager.findFragmentByTag("voice_bottom_sheet") as? VoiceBottomSheet

    private fun revisaoAberta(): AlertDialog? =
        ShadowDialog.getShownDialogs().filterIsInstance<AlertDialog>()
            .lastOrNull { it.isShowing && campoDe(it.window!!.decorView) != null }

    private fun campoDe(view: View): EditText? = when (view) {
        is EditText -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { campoDe(view.getChildAt(it)) }
        else -> null
    }

    private fun ocioso() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PASSO_MS))

    // A lista de vozes é montada fora da thread principal: espera em tempo real e roda a fila da principal.
    private fun esperar(condicao: () -> Boolean) {
        repeat(TENTATIVAS) {
            ocioso()
            if (condicao()) return
            Thread.sleep(PASSO_MS)
        }
        assertTrue("condição não atendida a tempo", condicao())
    }
}
