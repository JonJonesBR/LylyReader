package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import com.jonjonesbr.audiobookgen.domain.Camada
import com.jonjonesbr.audiobookgen.domain.CoresLeitura
import com.jonjonesbr.audiobookgen.domain.EstiloGrifo
import com.jonjonesbr.audiobookgen.domain.TemaLeitura

private const val TRACO_DP = 1.5f

private const val CONTRASTE_TRACO = 3.0
private const val CONTRASTE_MINIMO_TEXTO = 2.0
private const val PESO_PALAVRA = 0.4f

private fun tinta(fundo: Int) = if (ColorUtils.calculateContrast(Color.BLACK, fundo) >
    ColorUtils.calculateContrast(Color.WHITE, fundo)
) Color.BLACK else Color.WHITE

internal class Grifo(val tema: TemaLeitura, val base: Int = 0, val personalizadas: CoresLeitura = CoresLeitura()) {
    private val cores = personalizadas.cores
    val estilo = personalizadas.estilo
    val papel = cores[Camada.PAPEL] ?: paletaDoLeitor(tema).fundo
    // Um papel personalizado pode inverter a luminosidade do tema. Ajusta só as cores herdadas.
    private val temaDoPapel = when {
        Camada.PAPEL !in cores -> tema
        tinta(papel) == Color.BLACK -> TemaLeitura.CLARO
        else -> TemaLeitura.ESCURO
    }
    val paleta = paletaDoLeitor(temaDoPapel, base)
    private val escolhida = cores[Camada.TEXTO] ?: paleta.textoParagrafo
    val texto = escolhida.takeIf { ColorUtils.calculateContrast(it, papel) >= CONTRASTE_MINIMO_TEXTO }
        ?: tinta(papel)
    val paragrafo = cores[Camada.PARAGRAFO] ?: paleta.sync
    val barra = cores[Camada.BARRA] ?: paleta.barraSync
    val fundoNarrado = ColorUtils.compositeColors(paragrafo, papel)
    private val traco = paleta.barraSync.takeIf { ColorUtils.calculateContrast(it, fundoNarrado) >= CONTRASTE_TRACO }
        ?: tinta(fundoNarrado)
    val trecho = cores[Camada.TRECHO] ?: if (estilo == EstiloGrifo.PREENCHIMENTO) {
        corDoTrechoLido(temaDoPapel, base)
    } else traco
    val palavra = cores[Camada.PALAVRA] ?: if (estilo == EstiloGrifo.PREENCHIMENTO) {
        corDaPalavraAtual(temaDoPapel, base)
    } else ColorUtils.blendARGB(traco, tinta(fundoNarrado), PESO_PALAVRA)

    fun cor(camada: Camada) = when (camada) {
        Camada.PAPEL -> papel
        Camada.TEXTO -> escolhida
        Camada.PARAGRAFO -> paragrafo
        Camada.BARRA -> barra
        Camada.TRECHO -> trecho
        Camada.PALAVRA -> palavra
    }

    fun contraste(): Double {
        val fundos = mutableListOf(papel, fundoNarrado)
        if (estilo == EstiloGrifo.PREENCHIMENTO) {
            fundos.add(ColorUtils.compositeColors(trecho, fundoNarrado))
            fundos.add(ColorUtils.compositeColors(palavra, fundoNarrado))
        }
        return fundos.minOf { ColorUtils.calculateContrast(escolhida, it) }
    }
}

internal open class MarcaGuiada(cor: Int, val estilo: EstiloGrifo) : BackgroundColorSpan(cor) {
    override fun updateDrawState(textPaint: TextPaint) {
        if (estilo == EstiloGrifo.PREENCHIMENTO && Color.alpha(backgroundColor) != 0) {
            super.updateDrawState(textPaint)
        }
    }
}

/** Desenha sobre o layout pronto sem substituir o texto, interferir na seleção ou mudar a paginação. */
class TextoComGrifo @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatTextView(context, attrs) {
    private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * TRACO_DP
        strokeJoin = Paint.Join.ROUND
    }
    private val caminho = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val linhas = layout
        val conteudo = text as? Spanned
        if (linhas == null || conteudo == null) return
        if (conteudo.nextSpanTransition(-1, conteudo.length, MarcaGuiada::class.java) == conteudo.length) return
        val marcas = conteudo.getSpans(0, conteudo.length, MarcaGuiada::class.java)
        canvas.withTranslation(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat()) {
            marcas.forEach { marca ->
                traco.color = marca.backgroundColor
                val inicio = conteudo.getSpanStart(marca)
                val fim = conteudo.getSpanEnd(marca)
                when (marca.estilo) {
                    EstiloGrifo.PREENCHIMENTO -> Unit
                    EstiloGrifo.CONTORNO -> {
                        linhas.getSelectionPath(inicio, fim, caminho)
                        drawPath(caminho, traco)
                    }
                    EstiloGrifo.SUBLINHADO -> sublinhar(this, linhas, inicio, fim)
                }
            }
        }
    }

    private fun sublinhar(canvas: Canvas, linhas: Layout, inicio: Int, fim: Int) {
        for (linha in linhas.getLineForOffset(inicio)..linhas.getLineForOffset(fim - 1)) {
            val esquerda = if (inicio <= linhas.getLineStart(linha)) linhas.getLineLeft(linha)
                else linhas.getPrimaryHorizontal(inicio)
            val direita = if (fim >= linhas.getLineEnd(linha)) linhas.getLineRight(linha)
                else linhas.getPrimaryHorizontal(fim)
            val y = linhas.getLineBaseline(linha) + traco.strokeWidth * 2
            canvas.drawLine(esquerda, y, direita, y, traco)
        }
    }
}
