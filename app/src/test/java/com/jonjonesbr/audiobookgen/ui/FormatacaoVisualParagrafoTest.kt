package com.jonjonesbr.audiobookgen.ui

import android.graphics.Typeface
import android.text.Spannable
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.EstiloInline
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.TipoEstiloInline
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
@Suppress("MagicNumber")
class FormatacaoVisualParagrafoTest {

    private fun criarAdapter(paragrafos: List<Paragrafo>): Pair<ParagrafoAdapter, RecyclerViewParagrafos> {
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
        adapter.atualizarEstado(
            paragrafos = paragrafos,
            selecaoInicio = null,
            selecaoFim = null,
            syncAtual = -1,
            progressPct = 0f,
            tamanhoFonte = 16f,
            espacamento = 1.5f,
            tema = TemaLeitura.CLARO,
        )
        return adapter to rv
    }

    @Test
    fun renderizaHierarquiaEditorialEEstilosInlineMantendoTextoOriginal() {
        val paragrafos = listOf(
            Paragrafo("Capítulo 1", 0, 0, TipoParagrafo.TITULO),
            Paragrafo(
                texto = "Ele pensou com calma[1].",
                charOffset = 12,
                indiceCapitulo = 0,
                tipo = TipoParagrafo.CORPO,
                estilos = listOf(EstiloInline(11, 20, TipoEstiloInline.ITALICO))
            ),
            Paragrafo("Uma citação marcante.", 40, 0, TipoParagrafo.CITACAO),
            Paragrafo("* * *", 65, 0, TipoParagrafo.SEPARADOR)
        )
        val (adapter, rv) = criarAdapter(paragrafos)
        val vh = adapter.onCreateViewHolder(rv, 0) as ParagrafoAdapter.VHLeitura

        adapter.onBindViewHolder(vh, 0)
        val tamanhoTitulo = vh.tv.textSize
        val topoTitulo = vh.tv.paddingTop
        assertTrue(
            "titulo esperado em negrito: style=${vh.tv.typeface?.style} fake=${vh.tv.paint.isFakeBoldText}",
            vh.tv.typeface.isBold || vh.tv.paint.isFakeBoldText
        )

        adapter.onBindViewHolder(vh, 1)
        assertTrue(tamanhoTitulo > vh.tv.textSize)
        assertTrue(topoTitulo > vh.tv.paddingTop)
        assertEquals("Ele pensou com calma[1].", vh.tv.text.toString())
        val sp = vh.tv.text as Spannable
        val estilos = sp.getSpans(0, sp.length, StyleSpan::class.java)
        assertTrue(estilos.any { it.style == Typeface.ITALIC })
        val notas = sp.getSpans(0, sp.length, RelativeSizeSpan::class.java)
        assertEquals(1, notas.size)

        adapter.onBindViewHolder(vh, 2)
        assertTrue(
            "citacao esperada em italico: style=${vh.tv.typeface?.style} skew=${vh.tv.paint.textSkewX}",
            vh.tv.typeface.isItalic || vh.tv.paint.textSkewX != 0f
        )
        assertTrue(vh.tv.paddingStart > vh.paddingStartBase)

        adapter.onBindViewHolder(vh, 3)
        assertEquals(View.TEXT_ALIGNMENT_CENTER, vh.tv.textAlignment)
        assertEquals("* * *", vh.tv.text.toString())
    }
}
