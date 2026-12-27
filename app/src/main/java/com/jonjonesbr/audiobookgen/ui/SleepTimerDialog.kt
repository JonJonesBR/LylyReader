package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.service.SleepTimerManager
import com.jonjonesbr.audiobookgen.util.PRESETS_SONECA_MIN
import com.jonjonesbr.audiobookgen.util.abrirExpandida
import com.jonjonesbr.audiobookgen.util.manterAcimaDaBarraDeNavegacao
import android.app.Activity
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Date

class RetornoSoneca(val destino: String, val tocar: () -> Unit)

/**
 * Diálogo de seleção do sleep timer, compartilhado entre o mini-player ([BasePlayerActivity])
 * e a leitura guiada ([ReaderActivity]). Presets de 1 toque (5/10/20/30/60/90/120 min) + slider
 * de 5 em 5 minutos pra qualquer valor entre eles — pedido do usuário, que achava os presets
 * antigos (15/30/45/60) pouco flexíveis.
 *
 * O botão "Fim do capítulo" só aparece com [sessionToken] (ou seja, na leitura guiada): a soneca de capítulo
 * depende do gatilho de fim de parágrafo do GuidedPlayerManager, que o audiobook não tem.
 */
object SleepTimerDialog {

    private const val MS_POR_MINUTO = 60_000L
    private const val MINUTOS_POR_HORA = 60
    private const val ACRESCIMO_CURTO = 5
    private const val ACRESCIMO_LONGO = 15

    /** Texto de um preset: "5 min", "1 h", "1 h 30" (o número vai no texto, o TalkBack lê a unidade junto). */
    private fun rotuloPreset(activity: Activity, min: Int): String = when {
        min < MINUTOS_POR_HORA -> activity.getString(R.string.sleep_timer_chip_minutos, min)
        min % MINUTOS_POR_HORA == 0 -> activity.getString(R.string.sleep_timer_chip_horas, min / MINUTOS_POR_HORA)
        else -> activity.getString(
            R.string.sleep_timer_chip_horas_minutos, min / MINUTOS_POR_HORA, min % MINUTOS_POR_HORA
        )
    }

    /** Descrição falada de um preset ("5 minutos", "1 hora", "1 hora e 30 minutos"); o TalkBack lê mal "1 h 30". */
    private fun descricaoPreset(activity: Activity, min: Int): String {
        val res = activity.resources
        return when {
            min < MINUTOS_POR_HORA -> res.getQuantityString(R.plurals.tempo_minutos, min, min)
            min % MINUTOS_POR_HORA == 0 -> {
                val horas = min / MINUTOS_POR_HORA
                res.getQuantityString(R.plurals.tempo_horas, horas, horas)
            }
            else -> {
                val horas = min / MINUTOS_POR_HORA
                val minutos = min % MINUTOS_POR_HORA
                activity.getString(
                    R.string.sleep_timer_cd_horas_minutos,
                    res.getQuantityString(R.plurals.tempo_horas, horas, horas),
                    res.getQuantityString(R.plurals.tempo_minutos, minutos, minutos)
                )
            }
        }
    }

    /** [sessionToken]: token da sessão de leitura guiada vigente (GuidedPlayerManager.sessionToken),
     *  ou null quando a soneca não é para uma sessão de leitura guiada (ex.: mini-player de
     *  áudio convertido). Repassado a SleepTimerManager.start() para travar a soneca à sessão
     *  certa — ver SleepTimerManager.armedToken. */
    fun show(
        activity: AppCompatActivity,
        sessionToken: Long? = null,
        aoArmar: () -> Unit = {},
        retorno: () -> RetornoSoneca? = { null },
    ) {
        val stm = SleepTimerManager
        val view = activity.layoutInflater.inflate(R.layout.bottom_sheet_sleep_timer, null)
        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(view)
        dialog.abrirExpandida()
        dialog.manterAcimaDaBarraDeNavegacao(view)

        val voltar = view.findViewById<Button>(R.id.btnSonecaVoltar)
        configurarRetorno(voltar, dialog, retorno())

        val btnFimDoCapitulo = view.findViewById<Button>(R.id.btnSonecaFimCapitulo)
        if (sessionToken != null) {
            btnFimDoCapitulo.visibility = View.VISIBLE
            btnFimDoCapitulo.setOnClickListener {
                aoArmar()
                stm.armarFimDoCapitulo(sessionToken)
                Toast.makeText(activity, R.string.toast_sleep_timer_fim_capitulo, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        // fechar = false: ajuste passo a passo (TalkBack, teclado), que vale já mas mantém o diálogo aberto.
        fun aplicar(min: Int, fechar: Boolean = true) {
            if (min <= 0) {
                stm.cancel()
                if (fechar) Toast.makeText(activity, R.string.toast_sleep_timer_off, Toast.LENGTH_SHORT).show()
            } else {
                aoArmar()
                if (!fechar) configurarRetorno(voltar, dialog, retorno())
                stm.start(min * MS_POR_MINUTO, sessionToken)
                if (fechar) {
                    val hora = horaDaPausa(activity, min * MS_POR_MINUTO)
                    val aviso = activity.getString(R.string.toast_sleep_timer_set, min, hora)
                    Toast.makeText(activity, aviso, Toast.LENGTH_SHORT).show()
                }
            }
            if (fechar) dialog.dismiss()
        }

        configurarPresets(activity, view) { aplicar(it) }
        view.findViewById<Button>(R.id.btnSonecaOff).setOnClickListener { aplicar(0) }
        configurarPersonalizada(activity, view, ::aplicar)
        configurarAcrescimo(view, R.id.btnSonecaMais5, ACRESCIMO_CURTO)
        configurarAcrescimo(view, R.id.btnSonecaMais15, ACRESCIMO_LONGO)
        dialog.show()
        observarContagem(activity, dialog, view)
    }

    private fun configurarPresets(activity: Activity, view: View, aplicar: (Int) -> Unit) {
        val idsPresets = listOf(
            R.id.btnSoneca5, R.id.btnSoneca10, R.id.btnSoneca20, R.id.btnSoneca30,
            R.id.btnSoneca60, R.id.btnSoneca90, R.id.btnSoneca120
        )
        idsPresets.zip(PRESETS_SONECA_MIN.toList()) { id, min ->
            view.findViewById<Button>(id).apply {
                text = rotuloPreset(activity, min)
                // O texto curto ("1 h 30") não é lido por extenso pelo TalkBack: a descrição falada vai aqui.
                contentDescription = descricaoPreset(activity, min)
                setOnClickListener { aplicar(min) }
            }
        }
    }

    private fun configurarRetorno(botao: Button, dialog: BottomSheetDialog, retorno: RetornoSoneca?) {
        botao.isVisible = retorno != null
        if (retorno == null) return
        botao.text = botao.context.getString(R.string.sleep_timer_voltar, retorno.destino)
        botao.setOnClickListener {
            dialog.dismiss()
            retorno.tocar()
        }
    }

    private fun horaDaPausa(activity: Activity, restanteMs: Long): String =
        DateFormat.getTimeFormat(activity).format(Date(System.currentTimeMillis() + restanteMs))

    private fun configurarAcrescimo(view: View, id: Int, min: Int) {
        view.findViewById<Button>(id).apply {
            text = context.getString(R.string.sleep_timer_add, min)
            contentDescription = context.getString(R.string.sleep_timer_cd_add, min)
            setOnClickListener { SleepTimerManager.prolongar(min) }
        }
    }

    private fun observarContagem(activity: AppCompatActivity, dialog: BottomSheetDialog, view: View) {
        val stm = SleepTimerManager
        val titulo = view.findViewById<TextView>(R.id.tvSonecaTitulo)
        val linha = view.findViewById<View>(R.id.linhaSonecaProlongar)
        val pausa = view.findViewById<TextView>(R.id.tvSonecaPausa)
        fun atualizar(ms: Long?, fim: Boolean) {
            titulo.text = when {
                fim -> activity.getString(R.string.sleep_timer_title_fim_capitulo)
                ms != null -> activity.getString(R.string.sleep_timer_title_active, stm.formatRemaining(ms))
                else -> activity.getString(R.string.sleep_timer_label)
            }
            linha.isVisible = ms != null && !fim
            if (ms != null) {
                val hora = activity.getString(R.string.sleep_timer_pause_at, horaDaPausa(activity, ms))
                if (pausa.text != hora) pausa.text = hora
            }
        }
        val tarefa = activity.lifecycleScope.launch {
            try {
                activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    combine(stm.remainingMs, stm.fimDoCapitulo) { ms, fim -> ms to fim }.collect { (ms, fim) ->
                        atualizar(ms, fim)
                    }
                }
            } finally {
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener { tarefa.cancel() }
    }

    private fun configurarPersonalizada(activity: Activity, view: View, aplicar: (Int, Boolean) -> Unit) {
        val prefs = AppPrefs(activity)
        val tvPersonalizada = view.findViewById<TextView>(R.id.tvSonecaPersonalizada)
        val slider = view.findViewById<Slider>(R.id.sliderSoneca)
        val repetir = view.findViewById<Button>(R.id.btnSonecaRepetir)
        fun mostrarDuracao(min: Int) {
            tvPersonalizada.text = if (min <= 0) activity.getString(R.string.sleep_timer_custom_off_label)
                else activity.getString(R.string.sleep_timer_custom_label, min)
        }
        fun mostrarAtalho(min: Int) {
            repetir.isVisible = true
            repetir.text = activity.getString(R.string.sleep_timer_repeat, min)
            repetir.setOnClickListener { aplicar(min, true) }
        }
        fun escolher(min: Int, fechar: Boolean) {
            if (min > 0) {
                prefs.sonecaPersonalizadaMin = min
                mostrarAtalho(min)
            }
            aplicar(min, fechar)
        }
        val ultima = prefs.sonecaPersonalizadaMin
        if (ultima > 0 && ultima <= slider.valueTo && ultima % slider.stepSize.toInt() == 0) {
            slider.value = ultima.toFloat()
            mostrarAtalho(ultima)
        }
        mostrarDuracao(slider.value.toInt())
        slider.setLabelFormatter { valor ->
            if (valor > 0) horaDaPausa(activity, valor.toInt() * MS_POR_MINUTO)
            else activity.getString(R.string.sleep_timer_off_option)
        }
        var arrastando = false
        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val min = value.toInt()
            mostrarDuracao(min)
            // TalkBack e teclado mudam o valor sem arraste: liga a soneca já, sem fechar o diálogo.
            if (!arrastando) escolher(min, fechar = false)
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) { arrastando = true }
            override fun onStopTrackingTouch(slider: Slider) {
                arrastando = false
                escolher(slider.value.toInt(), fechar = true)
            }
        })
    }
}
