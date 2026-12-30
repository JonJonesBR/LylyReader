package com.jonjonesbr.audiobookgen.ui

import android.text.Spannable
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.Capitulo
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
class ParagrafoAdapterDiffTest {

    @Test
    fun posicoesSelecaoAlteradasCalculaDiferencaSimetrica() {
        assertEquals(listOf(2, 3, 4), posicoesSelecaoAlteradas(null, null, 2, 4, 10))
        assertEquals(listOf(5, 6), posicoesSelecaoAlteradas(2, 4, 2, 6, 10))
        assertEquals(listOf(2, 6), posicoesSelecaoAlteradas(2, 6, 3, 5, 10))
        assertEquals(listOf(3, 4, 5), posicoesSelecaoAlteradas(3, 5, null, null, 10))
        assertEquals(emptyList<Int>(), posicoesSelecaoAlteradas(3, 5, 3, 5, 10))
        assertEquals(emptyList<Int>(), posicoesSelecaoAlteradas(-3, -1, 12, 15, 10))
    }

    @Test
    fun posicoesDestaquesEBuscaAlteradasRetornamApenasAfetados() {
        val antigos = mapOf(1 to listOf(0..3), 4 to listOf(2..5))
        val novos = mapOf(1 to listOf(0..3), 4 to listOf(2..8), 7 to listOf(0..2))
        assertEquals(listOf(4, 7), posicoesDestaquesAlteradas(antigos, novos, 10))
        assertEquals(emptyList<Int>(), posicoesDestaquesAlteradas(antigos, antigos, 10))

        assertEquals(listOf(1, 3, 5), posicoesBuscaAlteradas(listOf(1, 5), listOf(3, 5), 10))
        assertEquals(emptyList<Int>(), posicoesBuscaAlteradas(emptyList(), emptyList(), 10))
    }

    @Test
    fun adapterRepintaSoItensAlteradosEmSelecaoDestaquesEBusca() {
        val (rv, adapter) = criarAdapter()
        val paragrafos = List(8) { Paragrafo("Parágrafo $it de teste.", it, 0) }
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

        val alterados = mutableListOf<Int>()
        var resetsTotais = 0
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                resetsTotais++
            }

            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                for (i in positionStart until positionStart + itemCount) alterados.add(i)
            }
        })

        adapter.atualizarEstado(
            paragrafos = paragrafos,
            selecaoInicio = 2,
            selecaoFim = 3,
            syncAtual = -1,
            progressPct = 0f,
            tamanhoFonte = 16f,
            espacamento = 1.5f,
            tema = TemaLeitura.CLARO,
        )
        assertEquals(0, resetsTotais)
        assertEquals(listOf(2, 3), alterados)

        alterados.clear()
        adapter.atualizarDestaques(mapOf(5 to listOf(0..4)))
        assertEquals(0, resetsTotais)
        assertEquals(listOf(5), alterados)

        alterados.clear()
        adapter.atualizarBusca(listOf(1, 6), 0, mapOf(1 to listOf(0..3), 6 to listOf(0..3)))
        assertEquals(0, resetsTotais)
        assertEquals(listOf(1, 6), alterados)

        alterados.clear()
        adapter.atualizarBusca(emptyList(), -1, emptyMap())
        assertEquals(0, resetsTotais)
        assertEquals(listOf(1, 6), alterados)
        assertEquals(8, rv.adapter?.itemCount)
    }

    @Test
    fun zerarProgressoNoParagrafoEmSyncLimpaSpansNoLugar() {
        val (rv, adapter) = criarAdapter()
        val paragrafos = listOf(Paragrafo("Olá mundo tranquilo", 0, 0))
        adapter.atualizarPalavraSync(4..8, repintarAgora = false)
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
        val vh = adapter.onCreateViewHolder(rv, 0) as ParagrafoAdapter.VHLeitura
        adapter.onBindViewHolder(vh, 0)
        val original = vh.tv.text

        val payloads = mutableListOf<Any>()
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                payload?.let { payloads.add(it) }
            }
        })
        adapter.atualizarPalavraSync(null, repintarAgora = false)
        adapter.atualizarProgresso(0f)
        assertEquals(1, payloads.size)

        adapter.onBindViewHolder(vh, 0, payloads)
        assertSame(original, vh.tv.text)
        val texto = vh.tv.text as Spannable
        assertEquals(0, texto.getSpans(0, texto.length, SpanDoTrechoLido::class.java).size)
        assertEquals(0, texto.getSpans(0, texto.length, SpanDaPalavraAtual::class.java).size)
    }

    @Test
    fun capituloTocAdapterNotificaApenasItensQueMudaramDeSelecao() {
        val capitulos = List(5) { Capitulo("Capítulo ${it + 1}", it * 10, it * 10 + 9) }
        val selecionados = mutableSetOf(1)
        val adapter = CapituloTocAdapter(capitulos, atual = 0, selecionados = selecionados, onCapituloTocado = {})

        val alterados = mutableListOf<Int>()
        var resetsTotais = 0
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() {
                resetsTotais++
            }

            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                for (i in positionStart until positionStart + itemCount) alterados.add(i)
            }
        })

        adapter.marcarIntervalo(1..3)
        assertEquals(0, resetsTotais)
        assertEquals(listOf(2, 3), alterados)

        alterados.clear()
        adapter.marcarTodosVisiveis(true)
        assertEquals(0, resetsTotais)
        assertEquals(listOf(0, 4), alterados)
    }

    private fun criarAdapter(): Pair<RecyclerViewParagrafos, ParagrafoAdapter> {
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
        return rv to adapter
    }
}
