package com.jonjonesbr.audiobookgen.ui

import android.graphics.Color
import android.widget.EditText
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.lerHex
import kotlin.math.roundToInt

private const val CANAIS_HSV = 3
private const val CEM = 100
private const val CIRCULO = 360
private const val ALFA_MAX = 255

internal class SeletorHex(
    private val activity: AppCompatActivity,
    private var cor: Int,
    private val alfa: Boolean,
    private val simular: (Int) -> Grifo
) {
    private val previa = PreviaGrifo(activity)
    private val conteudo = activity.coluna().apply { addView(previa.raiz) }
    private val campo = EditText(activity).apply {
        setHint(R.string.cores_hex)
        setSingleLine()
        setText(hex(cor))
        conteudo.addView(this)
    }
    private val matiz = controle(R.string.cor_destaque_matiz, CIRCULO)
    private val saturacao = controle(R.string.cor_destaque_saturacao, CEM)
    private val brilho = controle(R.string.cor_destaque_brilho, CEM)
    private val opacidade = TextView(activity)
    private var interno = false

    fun abrir(titulo: Int, selecionar: (Int?) -> Unit) {
        if (alfa) {
            conteudo.addView(opacidade)
            barra(CEM) { valor ->
                cor = ColorUtils.setAlphaComponent(cor, (valor * ALFA_MAX + CEM / 2) / CEM)
                atualizar()
            }.apply {
                progress = porcentagem(cor)
                contentDescription = activity.getString(R.string.cores_opacidade, progress)
            }
        }
        sincronizar()
        val dialogo = AlertDialog.Builder(activity).setTitle(titulo)
            .setView(ScrollView(activity).apply { addView(conteudo) })
            .setPositiveButton(android.R.string.ok) { _, _ -> selecionar(cor) }
            .setNeutralButton(R.string.cor_destaque_padrao) { _, _ -> selecionar(null) }
            .setNegativeButton(android.R.string.cancel, null).show()
        campo.doAfterTextChanged {
            val rgb = lerHex(it.toString())
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = rgb != null
            campo.error = if (rgb == null) activity.getString(R.string.cores_hex) else null
            if (!interno && rgb != null) {
                cor = ColorUtils.setAlphaComponent(rgb, Color.alpha(cor))
                sincronizar()
            }
        }
    }

    private fun sincronizar() {
        val hsv = FloatArray(CANAIS_HSV)
        Color.colorToHSV(cor, hsv)
        matiz.progress = hsv[0].roundToInt()
        saturacao.progress = (hsv[1] * CEM).roundToInt()
        brilho.progress = (hsv[2] * CEM).roundToInt()
        atualizar()
    }

    private fun atualizar() {
        opacidade.text = activity.getString(R.string.cores_opacidade, porcentagem(cor))
        previa.mostrar(simular(cor))
    }

    private fun controle(titulo: Int, limite: Int): SeekBar {
        conteudo.addView(TextView(activity).apply { setText(titulo) })
        return barra(limite) { dosControles() }.apply { contentDescription = activity.getString(titulo) }
    }

    private fun dosControles() {
        val hsv = floatArrayOf(
            matiz.progress.toFloat(), saturacao.progress.toFloat() / CEM, brilho.progress.toFloat() / CEM
        )
        cor = Color.HSVToColor(Color.alpha(cor), hsv)
        interno = true
        campo.setText(hex(cor))
        interno = false
        atualizar()
    }

    private fun barra(limite: Int, aoMudar: (Int) -> Unit) = SeekBar(activity).apply {
        max = limite
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(barra: SeekBar, valor: Int, usuario: Boolean) {
                if (usuario) aoMudar(valor)
            }
            override fun onStartTrackingTouch(barra: SeekBar) = Unit
            override fun onStopTrackingTouch(barra: SeekBar) = Unit
        })
        conteudo.addView(this)
    }
}
