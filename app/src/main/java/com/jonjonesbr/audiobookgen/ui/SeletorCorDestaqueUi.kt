package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.COR_DESTAQUE_PADRAO
import com.jonjonesbr.audiobookgen.domain.CorDestaquePredefinida
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.normalizarCorDestaque
import com.jonjonesbr.audiobookgen.util.dpToPx
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao

/**
 * Seletor visual de cor do destaque da leitura guiada (Issue #276): paleta rápida com cores
 * predefinidas (Padrão, Roxo, Amarelo, Verde, Azul, Rosa, Laranja) + seletor livre HSV com
 * prévia ao vivo adaptada ao tema de leitura.
 */
internal object SeletorCorDestaqueUi {
    private const val ALVO_TOQUE_DP = 48
    private const val BOLINHA_DP = 36
    private const val BORDA_SELECIONADA_DP = 3
    private const val BORDA_NORMAL_DP = 1
    private const val PAD_FOLHA_DP = 20
    private const val PAD_PREVIA_H_DP = 14
    private const val PAD_PREVIA_V_DP = 12
    private const val BARRA_PREVIA_DP = 4
    private const val ESPACO_SLIDER_DP = 10
    private const val MATIZ_MAX = 360
    private const val SATURACAO_MAX = 100
    private const val LUMINOSIDADE_MIN = 20
    private const val LUMINOSIDADE_MAX = 95
    private const val CEM_FLOAT = 100f
    private const val LIMIAR_LUMINANCIA_CLARA = 0.55
    private const val MASCARA_RGB = 0x00FFFFFF
    private const val BORDA_CINZA = 0x55888888
    private const val BORDA_SELECIONADA_COR = 0xFF1F1F1F.toInt()
    private const val FUNDO_BOTAO_LIVRE = 0x33888888
    private const val TEXTO_PREVIA_SP = 15f
    private const val TEXTO_TITULO_SP = 18f
    private const val TEXTO_SUB_SP = 13f
    private const val TEXTO_CHECK_SP = 15f
    private const val FRACAO_PREVIA_LIDA = 0.6f
    private const val CANAIS_HSV = 3

    /** Rótulo legível da cor escolhida, exibido em Ajustes › Aparência. */
    fun nomeDaCor(context: Context, corArgb: Int): String = when (CorDestaquePredefinida.porCor(corArgb)) {
        CorDestaquePredefinida.PADRAO -> context.getString(R.string.cor_destaque_padrao)
        CorDestaquePredefinida.ROXO -> context.getString(R.string.cor_destaque_roxo)
        CorDestaquePredefinida.AMARELO -> context.getString(R.string.cor_destaque_amarelo)
        CorDestaquePredefinida.VERDE -> context.getString(R.string.cor_destaque_verde)
        CorDestaquePredefinida.AZUL -> context.getString(R.string.cor_destaque_azul)
        CorDestaquePredefinida.ROSA -> context.getString(R.string.cor_destaque_rosa)
        CorDestaquePredefinida.LARANJA -> context.getString(R.string.cor_destaque_laranja)
        null -> context.getString(R.string.cor_destaque_personalizada_hex, formatarHex(corArgb))
    }

    /** Preenche [container] com as bolinhas de cores predefinidas + botão de cor livre. */
    fun popularPaleta(
        activity: AppCompatActivity,
        container: LinearLayout,
        corAtual: Int,
        temaPreview: () -> TemaLeitura,
        onEscolher: (Int) -> Unit
    ) {
        container.removeAllViews()
        val normalizada = normalizarCorDestaque(corAtual)
        val predefinidaAtual = CorDestaquePredefinida.porCor(normalizada)
        CorDestaquePredefinida.entries.forEach { opcao ->
            val corAmostra = if (opcao == CorDestaquePredefinida.PADRAO) {
                paletaDoLeitor(temaPreview()).barraSync
            } else {
                opcao.corArgb
            }
            val selecionada = predefinidaAtual == opcao
            val rotulo = nomeDaCor(activity, opcao.corArgb)
            val simbolo = when {
                selecionada -> "✓"
                opcao == CorDestaquePredefinida.PADRAO -> "A"
                else -> ""
            }
            container.addView(
                criarAmostra(activity, corAmostra, selecionada, simbolo, rotulo) {
                    onEscolher(opcao.corArgb)
                    popularPaleta(activity, container, opcao.corArgb, temaPreview, onEscolher)
                }
            )
        }
        val ehPersonalizada = predefinidaAtual == null
        val corBotaoLivre = if (ehPersonalizada) normalizada else FUNDO_BOTAO_LIVRE
        container.addView(
            criarAmostra(
                activity = activity,
                corFundo = corBotaoLivre,
                selecionada = ehPersonalizada,
                simbolo = if (ehPersonalizada) "✓" else "+",
                rotulo = activity.getString(R.string.cor_destaque_personalizada)
            ) {
                mostrarSeletorLivre(activity, normalizada, temaPreview()) { novaCor ->
                    onEscolher(novaCor)
                    popularPaleta(activity, container, novaCor, temaPreview, onEscolher)
                }
            }
        )
    }

    /** Folha usada na tela de Ajustes para escolher a cor do destaque com prévia no tema de leitura. */
    fun mostrarEmAjustes(activity: AppCompatActivity, appPrefs: AppPrefs, aoAlterar: () -> Unit) {
        val tema = TemaLeitura.entries.getOrElse(appPrefs.readerTema) { TemaLeitura.CLARO }
        val pad = activity.dpToPx(PAD_FOLHA_DP)
        var corSelecionada = appPrefs.readerCorDestaque

        val previa = TextView(activity).apply { textSize = TEXTO_PREVIA_SP }
        val paleta = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val rolagem = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(paleta)
        }

        fun atualizarPrevia(cor: Int) {
            corSelecionada = normalizarCorDestaque(cor)
            appPrefs.readerCorDestaque = corSelecionada
            aplicarPreviaDestaque(activity, previa, tema, corSelecionada)
            aoAlterar()
        }

        popularPaleta(activity, paleta, corSelecionada, { tema }, ::atualizarPrevia)
        aplicarPreviaDestaque(activity, previa, tema, corSelecionada)

        val raiz = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(activity).apply {
                setText(R.string.cor_destaque_titulo)
                textSize = TEXTO_TITULO_SP
            })
            addView(TextView(activity).apply {
                setText(R.string.cor_destaque_sub)
                textSize = TEXTO_SUB_SP
                setPadding(0, activity.dpToPx(BARRA_PREVIA_DP), 0, activity.dpToPx(PAD_PREVIA_V_DP))
            })
            addView(previa)
            addView(rolagem, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = activity.dpToPx(PAD_PREVIA_H_DP) })
        }

        BottomSheetDialog(activity).apply {
            setContentView(raiz)
            manterAcimaDaBarraDeNavegacao(raiz)
            show()
        }
    }

    /** Diálogo de cor livre (Matiz, Saturação, Luminosidade) com prévia ao vivo no tema do leitor. */
    @Suppress("LongMethod")
    fun mostrarSeletorLivre(
        activity: AppCompatActivity,
        corInicial: Int,
        temaPreview: TemaLeitura,
        onEscolher: (Int) -> Unit
    ) {
        val corBase = if (corInicial == COR_DESTAQUE_PADRAO) {
            CorDestaquePredefinida.ROXO.corArgb
        } else {
            normalizarCorDestaque(corInicial)
        }
        val hsv = FloatArray(CANAIS_HSV)
        Color.colorToHSV(corBase, hsv)
        val previa = TextView(activity).apply { textSize = TEXTO_PREVIA_SP }
        val tvHex = TextView(activity).apply { textSize = TEXTO_SUB_SP; gravity = Gravity.END }
        val seekMatiz = SeekBar(activity).apply { max = MATIZ_MAX; progress = hsv[0].toInt().coerceIn(0, MATIZ_MAX) }
        val seekSat = SeekBar(activity).apply {
            max = SATURACAO_MAX
            progress = (hsv[1] * SATURACAO_MAX).toInt().coerceIn(0, SATURACAO_MAX)
        }
        val seekLum = SeekBar(activity).apply {
            max = LUMINOSIDADE_MAX - LUMINOSIDADE_MIN
            progress = ((hsv[2] * SATURACAO_MAX).toInt() - LUMINOSIDADE_MIN).coerceIn(0, max)
        }

        fun corDosSliders(): Int = Color.HSVToColor(
            floatArrayOf(
                seekMatiz.progress.toFloat(),
                seekSat.progress / CEM_FLOAT,
                (seekLum.progress + LUMINOSIDADE_MIN) / CEM_FLOAT
            )
        )

        fun atualizar() {
            val cor = corDosSliders()
            tvHex.text = formatarHex(cor)
            aplicarPreviaDestaque(activity, previa, temaPreview, cor)
        }

        val ouvinte = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) = atualizar()
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        }
        seekMatiz.setOnSeekBarChangeListener(ouvinte)
        seekSat.setOnSeekBarChangeListener(ouvinte)
        seekLum.setOnSeekBarChangeListener(ouvinte)
        atualizar()

        val pad = activity.dpToPx(PAD_FOLHA_DP)
        val espaco = activity.dpToPx(ESPACO_SLIDER_DP)
        val conteudo = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, espaco, pad, 0)
            addView(previa)
            addView(tvHex)
            addView(rotuloSlider(activity, R.string.cor_destaque_matiz, espaco))
            addView(seekMatiz)
            addView(rotuloSlider(activity, R.string.cor_destaque_saturacao, espaco))
            addView(seekSat)
            addView(rotuloSlider(activity, R.string.cor_destaque_brilho, espaco))
            addView(seekLum)
        }

        AlertDialog.Builder(activity)
            .setTitle(R.string.cor_destaque_personalizada)
            .setView(conteudo)
            .setPositiveButton(android.R.string.ok) { _, _ -> onEscolher(corDosSliders()) }
            .setNeutralButton(R.string.cor_destaque_padrao) { _, _ -> onEscolher(COR_DESTAQUE_PADRAO) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Suppress("LongParameterList")
    private fun criarAmostra(
        activity: AppCompatActivity,
        corFundo: Int,
        selecionada: Boolean,
        simbolo: String,
        rotulo: String,
        onClick: () -> Unit
    ): FrameLayout {
        val alvoPx = activity.dpToPx(ALVO_TOQUE_DP)
        val bolinhaPx = activity.dpToPx(BOLINHA_DP)
        val claro = ColorUtils.calculateLuminance(corFundo) > LIMIAR_LUMINANCIA_CLARA
        val circulo = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(corFundo)
            val bordaPx = activity.dpToPx(if (selecionada) BORDA_SELECIONADA_DP else BORDA_NORMAL_DP)
            val corBorda = when {
                !selecionada -> BORDA_CINZA
                claro -> BORDA_SELECIONADA_COR
                else -> Color.WHITE
            }
            setStroke(bordaPx, corBorda)
        }
        val tv = TextView(activity).apply {
            background = circulo
            text = simbolo
            textSize = TEXTO_CHECK_SP
            gravity = Gravity.CENTER
            setTextColor(if (claro) BORDA_SELECIONADA_COR else Color.WHITE)
        }
        return FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(alvoPx, alvoPx)
            contentDescription = rotulo
            isSelected = selecionada
            addView(tv, FrameLayout.LayoutParams(bolinhaPx, bolinhaPx, Gravity.CENTER))
            setOnClickListener { onClick() }
        }
    }

    private fun aplicarPreviaDestaque(
        activity: AppCompatActivity,
        tv: TextView,
        tema: TemaLeitura,
        corDestaque: Int
    ) {
        val paleta = paletaDoLeitor(tema, corDestaque)
        val frase = activity.getString(R.string.cor_destaque_previa_texto)
        val corteTrecho = (frase.length * FRACAO_PREVIA_LIDA).toInt().coerceIn(1, frase.length)
        val inicioPalavra = frase.lastIndexOf(' ', (corteTrecho - 1).coerceAtLeast(0))
            .let { if (it < 0) 0 else it + 1 }
        val spannable = SpannableString(frase).apply {
            setSpan(
                BackgroundColorSpan(corDoTrechoLido(tema, corDestaque)),
                0,
                corteTrecho,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (corteTrecho > inicioPalavra) {
                setSpan(
                    BackgroundColorSpan(corDaPalavraAtual(tema, corDestaque)),
                    inicioPalavra,
                    corteTrecho,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        tv.text = spannable
        tv.setTextColor(paleta.textoParagrafo)
        val padH = activity.dpToPx(PAD_PREVIA_H_DP)
        val padV = activity.dpToPx(PAD_PREVIA_V_DP)
        tv.setPaddingRelative(padH, padV, padH, padV)
        val camadas = LayerDrawable(arrayOf<Drawable>(ColorDrawable(paleta.sync), ColorDrawable(paleta.barraSync)))
        camadas.setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        camadas.setLayerWidth(1, activity.dpToPx(BARRA_PREVIA_DP))
        tv.background = camadas
    }

    private fun rotuloSlider(activity: AppCompatActivity, textoRes: Int, topoPx: Int): TextView =
        TextView(activity).apply {
            setText(textoRes)
            textSize = TEXTO_SUB_SP
            setPadding(0, topoPx, 0, 0)
        }

    private fun formatarHex(corArgb: Int): String =
        String.format(java.util.Locale.US, "#%06X", corArgb and MASCARA_RGB)
}
