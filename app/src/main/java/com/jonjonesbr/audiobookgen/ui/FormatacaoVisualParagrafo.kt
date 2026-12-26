package com.jonjonesbr.audiobookgen.ui

import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.SuperscriptSpan
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jonjonesbr.audiobookgen.domain.AlinhamentoTexto
import com.jonjonesbr.audiobookgen.domain.EstiloInline
import com.jonjonesbr.audiobookgen.domain.FonteLeitura
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.TipoEstiloInline
import com.jonjonesbr.audiobookgen.domain.TipoParagrafo
import com.jonjonesbr.audiobookgen.domain.TipografiaLeitor
import com.jonjonesbr.audiobookgen.domain.detectarSpansDeNota
import com.jonjonesbr.audiobookgen.domain.espacoLetrasEm
import com.jonjonesbr.audiobookgen.domain.espacoParagrafosDp
import com.jonjonesbr.audiobookgen.domain.inferirTipoParagrafo

private const val ESCALA_TITULO = 1.25f
private const val ESCALA_SUBTITULO = 1.12f
private const val ESCALA_CITACAO = 0.96f
private const val ESCALA_NOTA = 0.75f
private const val ALPHA_SEPARADOR = 155
private const val ALPHA_NOTA = 165
private const val ESPACO_LETRAS_SEPARADOR = 0.25f
private const val EXTRA_TOPO_TITULO_DP = 12
private const val EXTRA_BASE_TITULO_DP = 6
private const val EXTRA_TOPO_SUBTITULO_DP = 8
private const val EXTRA_BASE_SUBTITULO_DP = 4
private const val RECUO_INICIO_CITACAO_DP = 20
private const val RECUO_FIM_CITACAO_DP = 12
private const val RECUO_INICIO_LISTA_DP = 16

/**
 * Resolve o [TipoParagrafo] efetivo para exibição e pausas: usa o tipo extraído quando presente
 * e cai na inferência leve de texto para livros salvos em cache antigo.
 */
internal fun tipoEfetivoDoParagrafo(par: Paragrafo): TipoParagrafo =
    if (par.tipo != TipoParagrafo.CORPO) par.tipo else inferirTipoParagrafo(par.texto)

private val TIPOS_SEM_JUSTIFICADO = setOf(
    TipoParagrafo.TITULO,
    TipoParagrafo.SUBTITULO,
    TipoParagrafo.SEPARADOR
)

/** Combina estilos inline extraídos com notas detectadas no texto sem duplicar intervalos de nota. */
internal fun estilosEfetivosDoParagrafo(par: Paragrafo): List<EstiloInline> {
    val notasDetectadas = detectarSpansDeNota(par.texto)
    return when {
        par.estilos.isEmpty() -> notasDetectadas
        notasDetectadas.isEmpty() -> par.estilos
        else -> {
            val notasExplicitas = par.estilos.filter { it.tipo == TipoEstiloInline.NOTA }
            val extras = notasDetectadas.filter { nota ->
                notasExplicitas.none { it.inicio < nota.fim && nota.inicio < it.fim }
            }
            if (extras.isEmpty()) par.estilos else par.estilos + extras
        }
    }
}

/**
 * Aplica hierarquia visual editorial (título, subtítulo, citação, separador, lista, corpo)
 * respeitando a fonte, tema e alinhamento escolhidos pelo usuário, sem descartar o layout à toa.
 */
internal fun TextView.aplicarFormatacaoDeBloco(
    aparencia: AparenciaLeitura,
    typefaceSerifado: Typeface?,
    typefaceDislexia: Typeface?,
    paddingStartBase: Int,
    paddingEndBase: Int
) {
    val escala = when (aparencia.tipo) {
        TipoParagrafo.TITULO -> ESCALA_TITULO
        TipoParagrafo.SUBTITULO -> ESCALA_SUBTITULO
        TipoParagrafo.CITACAO -> ESCALA_CITACAO
        else -> 1f
    }
    textSize = aparencia.tamanhoFonte * escala
    setLineSpacing(0f, aparencia.espacamento)
    val corEfetiva = if (aparencia.tipo == TipoParagrafo.SEPARADOR) {
        ColorUtils.setAlphaComponent(aparencia.corTexto, ALPHA_SEPARADOR)
    } else {
        aparencia.corTexto
    }
    setTextColor(corEfetiva)
    aplicarFonteEEspacosDeBloco(aparencia, typefaceSerifado, typefaceDislexia, paddingStartBase, paddingEndBase)
    aplicarAlinhamentoDeBloco(aparencia)
}

private fun TextView.aplicarFonteEEspacosDeBloco(
    aparencia: AparenciaLeitura,
    typefaceSerifado: Typeface?,
    typefaceDislexia: Typeface?,
    paddingStartBase: Int,
    paddingEndBase: Int
) {
    val fonteBase = when (aparencia.tipografia.fonte) {
        FonteLeitura.PADRAO -> Typeface.DEFAULT
        FonteLeitura.SERIFADA -> typefaceSerifado ?: Typeface.DEFAULT
        FonteLeitura.DISLEXIA -> typefaceDislexia ?: Typeface.DEFAULT
    }
    val estiloFonte = when (aparencia.tipo) {
        TipoParagrafo.TITULO, TipoParagrafo.SUBTITULO -> Typeface.BOLD
        TipoParagrafo.CITACAO -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }
    val fonteAlvo = if (estiloFonte == Typeface.NORMAL) fonteBase else Typeface.create(fonteBase, estiloFonte)
    if (typeface != fonteAlvo) typeface = fonteAlvo

    val espacoLetras = if (aparencia.tipo == TipoParagrafo.SEPARADOR) {
        ESPACO_LETRAS_SEPARADOR
    } else {
        espacoLetrasEm(aparencia.tipografia.espacoLetras)
    }
    if (letterSpacing != espacoLetras) letterSpacing = espacoLetras

    val dpBase = espacoParagrafosDp(aparencia.tipografia.espacoParagrafos)
    val padTop = dpParaPx(dpBase + extraTopoDp(aparencia.tipo))
    val padBottom = dpParaPx(dpBase + extraBaseDp(aparencia.tipo))
    val padStart = paddingStartBase + dpParaPx(recuoInicioDp(aparencia.tipo))
    val padEnd = paddingEndBase + dpParaPx(recuoFimDp(aparencia.tipo))
    val mudouH = paddingStart != padStart || paddingEnd != padEnd
    val mudouV = paddingTop != padTop || paddingBottom != padBottom
    if (mudouH || mudouV) {
        setPaddingRelative(padStart, padTop, padEnd, padBottom)
    }
}

private fun TextView.aplicarAlinhamentoDeBloco(aparencia: AparenciaLeitura) {
    val permiteJustificado = aparencia.tipo !in TIPOS_SEM_JUSTIFICADO
    val modo = if (permiteJustificado && aparencia.alinhamento == AlinhamentoTexto.JUSTIFICADO) {
        Layout.JUSTIFICATION_MODE_INTER_WORD
    } else {
        Layout.JUSTIFICATION_MODE_NONE
    }
    if (justificationMode != modo) justificationMode = modo

    val novoAlinhamento = when {
        aparencia.tipo == TipoParagrafo.SEPARADOR -> View.TEXT_ALIGNMENT_CENTER
        aparencia.alinhamento == AlinhamentoTexto.CENTRO -> View.TEXT_ALIGNMENT_CENTER
        aparencia.alinhamento == AlinhamentoTexto.DIREITA -> View.TEXT_ALIGNMENT_VIEW_END
        else -> View.TEXT_ALIGNMENT_VIEW_START
    }
    if (textAlignment != novoAlinhamento) textAlignment = novoAlinhamento
}

/** Aplica spans leves de itálico, negrito e nota de rodapé ao [SpannableString] sem mexer no texto. */
internal fun SpannableString.aplicarEstilosInline(estilos: List<EstiloInline>, corTexto: Int) {
    val maxLen = length
    val corNota = ColorUtils.setAlphaComponent(corTexto, ALPHA_NOTA)
    for (estilo in estilos) {
        val inicio = estilo.inicio.coerceIn(0, maxLen)
        val fim = estilo.fim.coerceIn(inicio, maxLen)
        if (fim <= inicio) continue
        when (estilo.tipo) {
            TipoEstiloInline.ITALICO -> setSpan(
                StyleSpan(Typeface.ITALIC), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            TipoEstiloInline.NEGRITO -> setSpan(
                StyleSpan(Typeface.BOLD), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            TipoEstiloInline.NOTA -> aplicarSpanDeNota(inicio, fim, corNota)
        }
    }
}

private fun SpannableString.aplicarSpanDeNota(inicio: Int, fim: Int, corNota: Int) {
    setSpan(RelativeSizeSpan(ESCALA_NOTA), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    setSpan(ForegroundColorSpan(corNota), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val primeiro = this[inicio]
    if (primeiro == '[' || primeiro.isDigit()) {
        setSpan(SuperscriptSpan(), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun TextView.dpParaPx(dp: Int): Int = if (dp == 0) {
    0
} else {
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).toInt()
}

private fun extraTopoDp(tipo: TipoParagrafo): Int = when (tipo) {
    TipoParagrafo.TITULO -> EXTRA_TOPO_TITULO_DP
    TipoParagrafo.SUBTITULO -> EXTRA_TOPO_SUBTITULO_DP
    else -> 0
}

private fun extraBaseDp(tipo: TipoParagrafo): Int = when (tipo) {
    TipoParagrafo.TITULO -> EXTRA_BASE_TITULO_DP
    TipoParagrafo.SUBTITULO -> EXTRA_BASE_SUBTITULO_DP
    else -> 0
}

private fun recuoInicioDp(tipo: TipoParagrafo): Int = when (tipo) {
    TipoParagrafo.CITACAO -> RECUO_INICIO_CITACAO_DP
    TipoParagrafo.LISTA -> RECUO_INICIO_LISTA_DP
    else -> 0
}

private fun recuoFimDp(tipo: TipoParagrafo): Int = when (tipo) {
    TipoParagrafo.CITACAO -> RECUO_FIM_CITACAO_DP
    else -> 0
}
