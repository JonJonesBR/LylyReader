package com.jonjonesbr.audiobookgen.ui

import android.os.Looper
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration

/** Estrela do seletor de vozes: marcar, girar e desmarcar, sem escolher a voz nem tocar amostra. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class VozFavoritaNoSeletorTest {

    private companion object {
        const val TENTATIVAS = 500
        const val PASSO_MS = 20L
    }

    private val contexto get() = ApplicationProvider.getApplicationContext<LeitorTesteApplication>()

    @Before
    fun limpar() {
        AppPrefs(contexto).vozesFavoritas = emptySet()
        TelaDeTesteDoComparador.previas = 0
    }

    @Test
    fun marcarSobreviveAoGiroEDesmarcarLimpa() {
        val controle = Robolectric.buildActivity(TelaDeTesteDoComparador::class.java).setup()
        controle.get().seletor.abrirSeletorVozes()
        esperar { lista(controle) != null }

        val (nome, estrela) = primeiraVoz(controle)
        assertEquals(contexto.getString(R.string.voice_favoritar_desc, nome), estrela.contentDescription)
        estrela.performClick()
        ocioso()
        assertEquals(1, AppPrefs(contexto).vozesFavoritas.size)
        assertNotNull("marcar fechou a lista", lista(controle))

        controle.recreate()
        esperar { lista(controle) != null }
        val (nomeDepois, marcada) = primeiraVoz(controle)
        assertEquals(nome, nomeDepois)
        assertEquals(contexto.getString(R.string.voice_desfavoritar_desc, nome), marcada.contentDescription)
        marcada.performClick()
        ocioso()
        assertTrue(AppPrefs(contexto).vozesFavoritas.isEmpty())
        assertEquals(0, TelaDeTesteDoComparador.previas)
    }

    private fun lista(controle: ActivityController<TelaDeTesteDoComparador>): RecyclerView? {
        val folha = controle.get().supportFragmentManager.findFragmentByTag("voice_bottom_sheet")
        return (folha as? VoiceBottomSheet)?.view?.findViewById(R.id.rvVozes)
    }

    /** Nome e estrela da primeira linha de voz, desenhada direto pelo adaptador (não depende de layout). */
    private fun primeiraVoz(controle: ActivityController<TelaDeTesteDoComparador>): Pair<String, ImageButton> {
        val lista = checkNotNull(lista(controle))
        val adaptador = checkNotNull(lista.adapter)
        return (0 until adaptador.itemCount).firstNotNullOf { posicao ->
            val holder = adaptador.createViewHolder(lista, adaptador.getItemViewType(posicao))
            adaptador.bindViewHolder(holder, posicao)
            holder.itemView.findViewById<ImageButton>(R.id.btnVoiceFavorite)?.let { estrela ->
                holder.itemView.findViewById<TextView>(R.id.tvVoiceName).text.toString() to estrela
            }
        }
    }

    private fun ocioso() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PASSO_MS))

    private fun esperar(condicao: () -> Boolean) {
        repeat(TENTATIVAS) {
            ocioso()
            if (condicao()) return
            Thread.sleep(PASSO_MS)
        }
        assertTrue("condição não atendida a tempo", condicao())
    }
}
