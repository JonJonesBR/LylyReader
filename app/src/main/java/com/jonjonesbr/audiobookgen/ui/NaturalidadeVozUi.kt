package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.widget.CompoundButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.ChipGroup
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.VariacaoVits
import java.util.Locale
import kotlin.math.abs

/**
 * Ajustes › Avançado: o interruptor "Diálogos com mais vida", o de "Reprodução alternativa (teste)" e a
 * expressividade do Pocket TTS: quatro atalhos (Padrão, Moderada, Expressiva, Máxima) e o valor salvo ao lado.
 * Também a variação da entonação das vozes Piper/VITS (Padrão, Viva, Bem viva).
 */
class NaturalidadeVozUi(private val activity: AppCompatActivity) {

    private val prefs = AppPrefs(activity)
    private val swDialogos: CompoundButton = activity.findViewById(R.id.swDialogosVivos)
    private val swPlayerAudioTrack: CompoundButton = activity.findViewById(R.id.swPlayerAudioTrack)
    private val tvExpr: TextView = activity.findViewById(R.id.tvPocketExpressividadeValor)
    private val chipsExpr: ChipGroup = activity.findViewById(R.id.chipsPocketExpressividade)
    private val tvPiper: TextView = activity.findViewById(R.id.tvPiperVariacaoValor)
    private val chipsPiper: ChipGroup = activity.findViewById(R.id.chipsPiperVariacao)
    private var carregando = false

    fun vincular() {
        activity.findViewById<android.view.View>(R.id.rowDialogosVivos).setOnClickListener { swDialogos.toggle() }
        activity.findViewById<android.view.View>(R.id.rowPlayerAudioTrack)
            .setOnClickListener { swPlayerAudioTrack.toggle() }
        swDialogos.setOnCheckedChangeListener { _, v -> prefs.dialogosVivos = v }
        swPlayerAudioTrack.setOnCheckedChangeListener { _, v -> prefs.playerAudioTrack = v }

        chipsExpr.setOnCheckedStateChangeListener { _, ids ->
            val valor = PRESETS.entries.firstOrNull { it.key == ids.firstOrNull() }?.value
            if (!carregando && valor != null) {
                prefs.pocketExpressividade = valor
                mostrarExpressividade(valor)
            }
        }
        chipsPiper.setOnCheckedStateChangeListener { _, ids ->
            val nivel = NIVEIS_PIPER.entries.firstOrNull { it.key == ids.firstOrNull() }?.value
            if (!carregando && nivel != null) {
                prefs.vitsVariacao = nivel
                mostrarVariacaoPiper(nivel)
            }
        }
        carregar()
    }

    /** Mostra os valores salvos (também depois de "Restaurar padrões de som"). */
    fun carregar() {
        carregando = true
        swDialogos.isChecked = prefs.dialogosVivos
        swPlayerAudioTrack.isChecked = prefs.playerAudioTrack
        mostrarExpressividade(prefs.pocketExpressividade)
        mostrarVariacaoPiper(prefs.vitsVariacao)
        carregando = false
    }

    private fun mostrarVariacaoPiper(nivel: Int) {
        val (chip, rotulo) = when (nivel) {
            VariacaoVits.VIVA -> R.id.chipPiperViva to R.string.piper_variacao_viva
            VariacaoVits.BEM_VIVA -> R.id.chipPiperBemViva to R.string.piper_variacao_bem_viva
            else -> R.id.chipPiperPadrao to R.string.piper_variacao_padrao
        }
        tvPiper.setText(rotulo)
        val antes = carregando
        carregando = true
        chipsPiper.check(chip)
        carregando = antes
    }

    private fun mostrarExpressividade(decimos: Int) {
        tvExpr.text = rotuloExpressividade(activity, decimos)
        // Um valor sem atalho próprio (o deslizante antigo deixava 2, 4, 5...) marca o atalho mais próximo.
        val atalho = atalhoExpressividadeMaisProximo(decimos, PRESETS.values)
        val chip = PRESETS.entries.first { it.value == atalho }.key
        val antes = carregando
        carregando = true
        chipsExpr.check(chip)
        carregando = antes
    }

    companion object {
        /** 0,3: o padrão anterior do app. */
        private const val POCKET_MODERADA = 3
        /** 0,7: o padrão dos autores do Pocket TTS (Kyutai). */
        private const val POCKET_EXPRESSIVA = 7
        private const val DECIMOS = 10f

        /** Atalhos: chip → expressividade em décimos. */
        private val PRESETS = linkedMapOf(
            R.id.chipExprContida to AppPrefs.POCKET_EXPRESSIVIDADE_CONTIDA,
            R.id.chipExprModerada to POCKET_MODERADA,
            R.id.chipExprExpressiva to POCKET_EXPRESSIVA,
            R.id.chipExprMaxima to AppPrefs.POCKET_EXPRESSIVIDADE_MAX
        )

        /** Atalhos da variação das vozes Piper: chip → nível. */
        private val NIVEIS_PIPER = linkedMapOf(
            R.id.chipPiperPadrao to VariacaoVits.PADRAO,
            R.id.chipPiperViva to VariacaoVits.VIVA,
            R.id.chipPiperBemViva to VariacaoVits.BEM_VIVA
        )

        /** "0,1 · Padrão", "0,5", "0,7 · Expressiva"… (o nome só aparece nos atalhos). */
        fun rotuloExpressividade(context: Context, decimos: Int): String {
            val numero = String.format(Locale.getDefault(), "%.1f", decimos / DECIMOS)
            val nome = when (decimos) {
                AppPrefs.POCKET_EXPRESSIVIDADE_CONTIDA -> R.string.pocket_expr_contida
                POCKET_MODERADA -> R.string.pocket_expr_moderada
                POCKET_EXPRESSIVA -> R.string.pocket_expr_expressiva
                AppPrefs.POCKET_EXPRESSIVIDADE_MAX -> R.string.pocket_expr_maxima
                else -> null
            }
            return nome?.let { context.getString(R.string.pocket_expr_valor, numero, context.getString(it)) } ?: numero
        }
    }
}

/**
 * Atalho de expressividade mais perto do valor salvo (em décimos). No empate, vale o primeiro da lista,
 * que é o menor: 5 marca Moderada (3), não Expressiva (7). Função pura, para o teste.
 */
internal fun atalhoExpressividadeMaisProximo(decimos: Int, atalhos: Collection<Int>): Int =
    atalhos.minBy { abs(it - decimos) }
