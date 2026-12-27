package com.jonjonesbr.audiobookgen.ui

import android.text.Spannable
import android.text.SpannableString
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
@Suppress("MagicNumber")
class ParagrafoAdapterPalavraEdgeTest {

    @Test
    fun aplicarPalavraAtualAplicaSpanComCorDoTemaEProtegeLimites() {
        val texto = SpannableString("Olá mundo")
        texto.aplicarPalavraAtual(4..99, Grifo(TemaLeitura.ESCURO))

        val spans = texto.getSpans(0, texto.length, SpanDaPalavraAtual::class.java)
        assertEquals(1, spans.size)
        assertEquals(corDaPalavraAtual(TemaLeitura.ESCURO), spans[0].backgroundColor)
        assertEquals(4, texto.getSpanStart(spans[0]))
        assertEquals(texto.length, texto.getSpanEnd(spans[0]))
    }

    @Test
    fun adapterDestacaPalavraAtivaNoParagrafoEmSyncELimpaAoRemover() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme)
        val raiz = LayoutInflater.from(activity).inflate(R.layout.activity_reader, FrameLayout(activity), false)
        val barraSelecao = raiz.findViewById<View>(R.id.barraSelecaoTexto)
        val rv = RecyclerViewParagrafos(activity).apply {
            layoutManager = LinearLayoutManager(activity)
        }
        val adapter = ParagrafoAdapter(
            activity = activity,
            recyclerView = rv,
            barraSelecaoTexto = barraSelecao,
            viewModel = mockk(relaxed = true),
            onLongPress = {},
            onToque = {},
            onDestacarTrecho = { _, _, _ -> },
        )
        rv.adapter = adapter
        val paragrafos = listOf(Paragrafo("Olá mundo tranquilo", 0, 0))

        adapter.atualizarPalavraSync(4..8, repintarAgora = false)
        adapter.atualizarEstado(
            paragrafos = paragrafos,
            selecaoInicio = null,
            selecaoFim = null,
            syncAtual = 0,
            progressPct = 0.25f,
            tamanhoFonte = 16f,
            espacamento = 1.5f,
            tema = TemaLeitura.SEPIA,
        )

        val vh = adapter.onCreateViewHolder(rv, 0) as ParagrafoAdapter.VHLeitura
        adapter.onBindViewHolder(vh, 0)
        val spansComPalavra = (vh.tv.text as Spannable).getSpans(0, vh.tv.text.length, SpanDaPalavraAtual::class.java)
        assertEquals(1, spansComPalavra.size)
        assertEquals(4, (vh.tv.text as Spannable).getSpanStart(spansComPalavra[0]))
        assertEquals(9, (vh.tv.text as Spannable).getSpanEnd(spansComPalavra[0]))
        assertEquals(corDaPalavraAtual(TemaLeitura.SEPIA), spansComPalavra[0].backgroundColor)

        val original = vh.tv.text
        val parciais = mutableListOf<Any>()
        var repinturas = 0
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                payload?.let { parciais.add(it) }
                repinturas += itemCount
            }
        })
        adapter.atualizarProgresso(0.35f)
        assertEquals(0, repinturas)
        adapter.atualizarProgresso(0.60f)
        assertEquals(1, repinturas)
        adapter.atualizarPalavraSync(10..18, repintarAgora = false)
        adapter.atualizarProgresso(0.65f)
        assertEquals(2, repinturas)
        assertEquals(2, parciais.size)
        adapter.onBindViewHolder(vh, 0, parciais)
        assertSame(original, vh.tv.text)
        conferirDestaquesNaUltimaPalavra(vh.tv.text as Spannable)

        adapter.atualizarPalavraSync(null, repintarAgora = false)
        adapter.onBindViewHolder(vh, 0)
        val spansSemPalavra = (vh.tv.text as? Spannable)?.getSpans(0, vh.tv.text.length, SpanDaPalavraAtual::class.java)
            ?: emptyArray()
        assertEquals(0, spansSemPalavra.size)
    }

    @Test
    fun primeiroAvancoDeProgressoNoParagrafoEmSyncMoveSpanNoLugar() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme)
        val raiz = LayoutInflater.from(activity).inflate(R.layout.activity_reader, FrameLayout(activity), false)
        val barraSelecao = raiz.findViewById<View>(R.id.barraSelecaoTexto)
        val rv = RecyclerViewParagrafos(activity).apply {
            layoutManager = LinearLayoutManager(activity)
        }
        val adapter = ParagrafoAdapter(
            activity = activity,
            recyclerView = rv,
            barraSelecaoTexto = barraSelecao,
            viewModel = mockk(relaxed = true),
            onLongPress = {},
            onToque = {},
            onDestacarTrecho = { _, _, _ -> },
        )
        rv.adapter = adapter
        val paragrafos = listOf(Paragrafo("Olá mundo tranquilo", 0, 0))
        adapter.atualizarEstado(
            paragrafos = paragrafos,
            selecaoInicio = null,
            selecaoFim = null,
            syncAtual = 0,
            progressPct = 0f,
            tamanhoFonte = 16f,
            espacamento = 1.5f,
            tema = TemaLeitura.SEPIA,
        )

        val vh = adapter.onCreateViewHolder(rv, 0) as ParagrafoAdapter.VHLeitura
        adapter.onBindViewHolder(vh, 0)
        val original = vh.tv.text
        val payloads = mutableListOf<Any>()
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                payload?.let { payloads.add(it) }
            }
        })

        adapter.atualizarEstado(
            paragrafos = paragrafos,
            selecaoInicio = null,
            selecaoFim = null,
            syncAtual = 0,
            progressPct = 0.5f,
            tamanhoFonte = 16f,
            espacamento = 1.5f,
            tema = TemaLeitura.SEPIA,
        )
        assertEquals(1, payloads.size)
        adapter.onBindViewHolder(vh, 0, payloads)
        assertSame(original, vh.tv.text)
        val faixas = (vh.tv.text as Spannable).getSpans(0, vh.tv.text.length, SpanDoTrechoLido::class.java)
        assertEquals(1, faixas.size)
    }

    private fun conferirDestaquesNaUltimaPalavra(atual: Spannable) {
        val faixa = atual.getSpans(0, atual.length, SpanDoTrechoLido::class.java).single()
        assertEquals(atual.length, atual.getSpanEnd(faixa))
        val palavra = atual.getSpans(0, atual.length, SpanDaPalavraAtual::class.java).single()
        assertEquals(10, atual.getSpanStart(palavra))
    }
}
