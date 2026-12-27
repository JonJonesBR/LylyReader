package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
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
    private const val LIMIAR_LUMINANCIA_CLARA = 0.55
    private const val BORDA_CINZA = 0x55888888
    private const val BORDA_SELECIONADA_COR = 0xFF1F1F1F.toInt()
    private const val FUNDO_BOTAO_LIVRE = 0x33888888
    private const val TEXTO_TITULO_SP = 18f
    private const val TEXTO_SUB_SP = 13f
    private const val TEXTO_CHECK_SP = 15f

    fun resumo(context: Context, prefs: AppPrefs): String =
        if (prefs.coresLeitura.cores.keys.any { it.aceitaAlfa }) context.getString(R.string.cor_destaque_personalizada)
        else nomeDaCor(context, prefs.readerCorDestaque)

    /** Rótulo legível da cor escolhida, exibido em Ajustes › Aparência. */
    fun nomeDaCor(context: Context, corArgb: Int): String = when (CorDestaquePredefinida.porCor(corArgb)) {
        CorDestaquePredefinida.PADRAO -> context.getString(R.string.cor_destaque_padrao)
        CorDestaquePredefinida.ROXO -> context.getString(R.string.cor_destaque_roxo)
        CorDestaquePredefinida.AMARELO -> context.getString(R.string.cor_destaque_amarelo)
        CorDestaquePredefinida.VERDE -> context.getString(R.string.cor_destaque_verde)
        CorDestaquePredefinida.AZUL -> context.getString(R.string.cor_destaque_azul)
        CorDestaquePredefinida.ROSA -> context.getString(R.string.cor_destaque_rosa)
        CorDestaquePredefinida.LARANJA -> context.getString(R.string.cor_destaque_laranja)
        null -> context.getString(R.string.cor_destaque_personalizada_hex, hex(corArgb))
    }

    /** Preenche [container] com as bolinhas de cores predefinidas + botão de cor livre. */
    fun popularPaleta(
        activity: AppCompatActivity,
        container: LinearLayout,
        grifo: Grifo,
        onEscolher: (Int) -> Unit
    ) {
        container.removeAllViews()
        val normalizada = normalizarCorDestaque(grifo.base)
        val individuais = grifo.personalizadas.cores.keys.any { it.aceitaAlfa }
        val predefinidaAtual = CorDestaquePredefinida.porCor(normalizada)
        fun escolher(cor: Int) {
            confirmarTroca(activity, individuais) {
                onEscolher(cor)
                popularPaleta(activity, container, Grifo(grifo.tema, cor, grifo.personalizadas.unificar()), onEscolher)
            }
        }
        CorDestaquePredefinida.entries.forEach { opcao ->
            val corAmostra = if (opcao == CorDestaquePredefinida.PADRAO) {
                paletaDoLeitor(grifo.tema).barraSync
            } else {
                opcao.corArgb
            }
            val selecionada = !individuais && predefinidaAtual == opcao
            val rotulo = nomeDaCor(activity, opcao.corArgb)
            val simbolo = when {
                selecionada -> "✓"
                opcao == CorDestaquePredefinida.PADRAO -> "A"
                else -> ""
            }
            container.addView(
                criarAmostra(activity, corAmostra, selecionada, simbolo, rotulo) {
                    escolher(opcao.corArgb)
                }
            )
        }
        val ehPersonalizada = !individuais && predefinidaAtual == null
        val corBotaoLivre = if (ehPersonalizada) normalizada else FUNDO_BOTAO_LIVRE
        container.addView(
            criarAmostra(
                activity = activity,
                corFundo = corBotaoLivre,
                selecionada = ehPersonalizada,
                simbolo = if (ehPersonalizada) "✓" else "+",
                rotulo = activity.getString(R.string.cor_destaque_personalizada)
            ) {
                mostrarSeletorLivre(activity, normalizada, grifo, ::escolher)
            }
        )
    }

    private fun confirmarTroca(activity: AppCompatActivity, individuais: Boolean, aplicar: () -> Unit) {
        if (!individuais) return aplicar()
        AlertDialog.Builder(activity).setMessage(R.string.cores_unificar)
            .setPositiveButton(R.string.perfil_aplicar) { _, _ -> aplicar() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Folha usada na tela de Ajustes para escolher a cor do destaque com prévia no tema de leitura. */
    fun mostrarEmAjustes(activity: AppCompatActivity, appPrefs: AppPrefs, aoAlterar: () -> Unit) {
        val tema = TemaLeitura.entries.getOrElse(appPrefs.readerTema) { TemaLeitura.CLARO }
        val pad = activity.dpToPx(PAD_FOLHA_DP)
        var corSelecionada = appPrefs.readerCorDestaque

        val previa = PreviaGrifo(activity)
        val paleta = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val rolagem = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(paleta)
        }

        fun atualizarPrevia(cor: Int) {
            corSelecionada = normalizarCorDestaque(cor)
            appPrefs.readerCorDestaque = corSelecionada
            appPrefs.coresLeitura = appPrefs.coresLeitura.unificar()
            previa.mostrar(Grifo(tema, corSelecionada, appPrefs.coresLeitura))
            aoAlterar()
        }

        popularPaleta(activity, paleta, Grifo(tema, corSelecionada, appPrefs.coresLeitura), ::atualizarPrevia)
        previa.mostrar(Grifo(tema, corSelecionada, appPrefs.coresLeitura))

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
            addView(previa.raiz)
            addView(rolagem, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = activity.dpToPx(PAD_PREVIA_H_DP) })
        }

        raiz.acao(R.string.cores_editor) {
            EditorCoresLeitura(activity, tema, corSelecionada, appPrefs.coresLeitura) { base, cores ->
                corSelecionada = base
                appPrefs.readerCorDestaque = base
                appPrefs.coresLeitura = cores
                previa.mostrar(Grifo(tema, base, cores))
                popularPaleta(activity, paleta, Grifo(tema, base, cores), ::atualizarPrevia)
                aoAlterar()
            }.abrir()
        }
        BottomSheetDialog(activity).apply {
            setContentView(androidx.core.widget.NestedScrollView(activity).apply { addView(raiz) })
            manterAcimaDaBarraDeNavegacao(raiz)
            show()
        }
    }

    private fun mostrarSeletorLivre(
        activity: AppCompatActivity,
        corInicial: Int,
        grifo: Grifo,
        onEscolher: (Int) -> Unit
    ) {
        val inicial = if (corInicial == COR_DESTAQUE_PADRAO) CorDestaquePredefinida.ROXO.corArgb else corInicial
        SeletorHex(activity, inicial, false) { Grifo(grifo.tema, it, grifo.personalizadas.unificar()) }
            .abrir(R.string.cor_destaque_personalizada) { onEscolher(it ?: COR_DESTAQUE_PADRAO) }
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
}
