package com.jonjonesbr.audiobookgen.ui

import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.PerfilVozPersonagem
import com.jonjonesbr.audiobookgen.domain.SpeakerGender
import java.util.Locale

internal data class PedidoPersonalizarVoz(
    val nomePersonagem: String,
    val speakerId: String,
    val voiceId: String,
    val fallbackEngine: String,
    val falaExemplo: String,
    val perfilInicial: PerfilVozPersonagem?
)

private data class PresetTimbrePersonagem(
    val rotuloRes: Int,
    val perfil: PerfilVozPersonagem
)

private class ControlesTimbrePersonagem(
    val conteudo: LinearLayout,
    val perfilAtual: () -> PerfilVozPersonagem,
    val aplicarNosSliders: (PerfilVozPersonagem) -> Unit
)

/**
 * Diálogo para personalizar o timbre e a entonação (tom, ritmo e agudos) de um personagem sobre
 * a voz base escolhida, com presets rápidos e prévia imediata na fala real do personagem.
 */
internal object PersonalizarVozPersonagemDialog {
    private const val PAD_HORIZONTAL_DP = 20
    private const val PAD_TOP_DP = 8
    private const val SPACE_LABEL_DP = 12
    private const val SPACE_SECTION_DP = 14
    private const val CHIP_MARGIN_END_DP = 6
    private const val TEXT_DESC_SP = 12f
    private const val TEXT_LABEL_SP = 14f

    @Suppress("MagicNumber")
    private val presets = listOf(
        PresetTimbrePersonagem(R.string.elenco_preset_natural, PerfilVozPersonagem.PADRAO),
        PresetTimbrePersonagem(R.string.elenco_preset_grave, PerfilVozPersonagem(-3, 4, -5)),
        PresetTimbrePersonagem(R.string.elenco_preset_aguda, PerfilVozPersonagem(3, 0, 4)),
        PresetTimbrePersonagem(R.string.elenco_preset_calma, PerfilVozPersonagem(-1, 3, -9)),
        PresetTimbrePersonagem(R.string.elenco_preset_agil, PerfilVozPersonagem(1, 0, 9)),
        PresetTimbrePersonagem(R.string.elenco_preset_suave, PerfilVozPersonagem(-2, 7, -3))
    )

    fun mostrar(
        activity: AppCompatActivity,
        pedido: PedidoPersonalizarVoz,
        onSalvar: (PerfilVozPersonagem?) -> Unit,
        onCancelar: () -> Unit = {}
    ) {
        val previa = PreviaFalaElenco(activity)
        val controles = montarControles(activity, pedido, previa)
        val dialogo = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.elenco_personalizar_titulo, pedido.nomePersonagem))
            .setView(controles.conteudo)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                previa.parar()
                onSalvar(controles.perfilAtual().takeIf { it.ativo })
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                previa.parar()
                onCancelar()
            }
            .setNeutralButton(R.string.timbre_reset, null)
            .create()
        dialogo.setOnDismissListener { previa.parar() }
        dialogo.show()
        dialogo.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            controles.aplicarNosSliders(PerfilVozPersonagem.PADRAO)
        }
    }

    /** Seletor rápido de gênero do personagem (Automático / Masculino / Feminino). */
    fun mostrarSeletorGenero(
        activity: AppCompatActivity,
        nomePersonagem: String,
        generoManualAtual: SpeakerGender?,
        onEscolher: (SpeakerGender?) -> Unit,
        onCancelar: () -> Unit = {}
    ) {
        val opcoes = arrayOf(
            activity.getString(R.string.elenco_genero_auto),
            activity.getString(R.string.voice_gender_male),
            activity.getString(R.string.voice_gender_female)
        )
        val selecionado = when (generoManualAtual) {
            SpeakerGender.MALE -> 1
            SpeakerGender.FEMALE -> 2
            else -> 0
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.elenco_genero_titulo, nomePersonagem))
            .setSingleChoiceItems(opcoes, selecionado) { dialog, which ->
                dialog.dismiss()
                val escolhido = when (which) {
                    1 -> SpeakerGender.MALE
                    2 -> SpeakerGender.FEMALE
                    else -> null
                }
                onEscolher(escolhido)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancelar() }
            .show()
    }

    @Suppress("LongMethod")
    private fun montarControles(
        activity: AppCompatActivity,
        pedido: PedidoPersonalizarVoz,
        previa: PreviaFalaElenco
    ): ControlesTimbrePersonagem {
        val dp = activity.resources.displayMetrics.density
        val inicial = (pedido.perfilInicial ?: PerfilVozPersonagem.PADRAO).normalizado()
        val espacoLabel = (SPACE_LABEL_DP * dp).toInt()

        val rotuloTom = TextView(activity).apply { textSize = TEXT_LABEL_SP; setPadding(0, espacoLabel, 0, 0) }
        val sliderTom = SeekBar(activity).apply {
            max = PerfilVozPersonagem.TOM_MAX - PerfilVozPersonagem.TOM_MIN
            progress = inicial.tomMeiosTons - PerfilVozPersonagem.TOM_MIN
        }
        val rotuloRitmo = TextView(activity).apply { textSize = TEXT_LABEL_SP; setPadding(0, espacoLabel, 0, 0) }
        val sliderRitmo = SeekBar(activity).apply {
            max = PerfilVozPersonagem.VELOCIDADE_MAX_PCT - PerfilVozPersonagem.VELOCIDADE_MIN_PCT
            progress = inicial.velocidadePct - PerfilVozPersonagem.VELOCIDADE_MIN_PCT
        }
        val rotuloAgudos = TextView(activity).apply { textSize = TEXT_LABEL_SP; setPadding(0, espacoLabel, 0, 0) }
        val sliderAgudos = SeekBar(activity).apply {
            max = PerfilVozPersonagem.AGUDOS_MAX - PerfilVozPersonagem.AGUDOS_MIN
            progress = inicial.agudosDb - PerfilVozPersonagem.AGUDOS_MIN
        }

        fun perfilAtual(): PerfilVozPersonagem = PerfilVozPersonagem(
            tomMeiosTons = sliderTom.progress + PerfilVozPersonagem.TOM_MIN,
            agudosDb = sliderAgudos.progress + PerfilVozPersonagem.AGUDOS_MIN,
            velocidadePct = sliderRitmo.progress + PerfilVozPersonagem.VELOCIDADE_MIN_PCT
        ).normalizado()

        fun atualizarRotulos() {
            val atual = perfilAtual()
            rotuloTom.text = rotuloDeTom(activity, atual.tomMeiosTons)
            rotuloRitmo.text = rotuloDeRitmo(activity, atual.velocidadePct)
            rotuloAgudos.text = rotuloDeAgudos(activity, atual.agudosDb)
        }

        fun aplicarNosSliders(perfil: PerfilVozPersonagem) {
            sliderTom.progress = perfil.tomMeiosTons - PerfilVozPersonagem.TOM_MIN
            sliderRitmo.progress = perfil.velocidadePct - PerfilVozPersonagem.VELOCIDADE_MIN_PCT
            sliderAgudos.progress = perfil.agudosDb - PerfilVozPersonagem.AGUDOS_MIN
            atualizarRotulos()
        }

        val ouvinte = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) = atualizarRotulos()
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        }
        sliderTom.setOnSeekBarChangeListener(ouvinte)
        sliderRitmo.setOnSeekBarChangeListener(ouvinte)
        sliderAgudos.setOnSeekBarChangeListener(ouvinte)
        atualizarRotulos()

        val btnPrevia = botaoPrevia(activity, pedido, previa, ::perfilAtual)
        val pad = (PAD_HORIZONTAL_DP * dp).toInt()
        val conteudo = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (PAD_TOP_DP * dp).toInt(), pad, 0)
            addView(TextView(activity).apply { setText(R.string.elenco_personalizar_desc); textSize = TEXT_DESC_SP })
            addView(barraDePresets(activity, dp, ::aplicarNosSliders))
            addView(rotuloTom)
            addView(sliderTom)
            addView(rotuloRitmo)
            addView(sliderRitmo)
            addView(rotuloAgudos)
            addView(sliderAgudos)
            addView(
                btnPrevia,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (SPACE_SECTION_DP * dp).toInt() }
            )
        }
        return ControlesTimbrePersonagem(conteudo, ::perfilAtual, ::aplicarNosSliders)
    }

    private fun botaoPrevia(
        activity: AppCompatActivity,
        pedido: PedidoPersonalizarVoz,
        previa: PreviaFalaElenco,
        perfilAtual: () -> PerfilVozPersonagem
    ): Button = Button(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        isAllCaps = false
        setText(R.string.elenco_personalizar_previa)
        setOnClickListener {
            previa.alternar(
                speakerId = pedido.speakerId,
                voiceId = pedido.voiceId,
                fallbackEngine = pedido.fallbackEngine,
                fala = pedido.falaExemplo,
                perfilVoz = perfilAtual().takeIf { it.ativo }
            ) {
                setText(
                    if (previa.idAtivo != null) R.string.elenco_personalizar_parar
                    else R.string.elenco_personalizar_previa
                )
            }
        }
    }

    private fun barraDePresets(
        activity: AppCompatActivity,
        dp: Float,
        aoEscolher: (PerfilVozPersonagem) -> Unit
    ): HorizontalScrollView {
        val linha = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (SPACE_LABEL_DP * dp).toInt(), 0, 0)
        }
        val margem = (CHIP_MARGIN_END_DP * dp).toInt()
        presets.forEach { preset ->
            val btn = Button(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                isAllCaps = false
                setText(preset.rotuloRes)
                setOnClickListener { aoEscolher(preset.perfil) }
            }
            linha.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = margem }
            )
        }
        return HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(linha)
        }
    }

    private fun rotuloDeTom(activity: AppCompatActivity, meiosTons: Int): String {
        val valor = if (meiosTons == 0) {
            activity.getString(R.string.timbre_pitch_default)
        } else {
            val texto = String.format(Locale.getDefault(), "%+.1f", meiosTons / 2f)
            activity.getString(R.string.timbre_pitch_value, texto)
        }
        return activity.getString(R.string.timbre_pitch_label, valor)
    }

    private fun rotuloDeRitmo(activity: AppCompatActivity, velocidadePct: Int): String {
        val valor = if (velocidadePct == 0) {
            activity.getString(R.string.timbre_pitch_default)
        } else {
            String.format(Locale.getDefault(), "%+d%%", velocidadePct)
        }
        return activity.getString(R.string.elenco_personalizar_ritmo_label, valor)
    }

    private fun rotuloDeAgudos(activity: AppCompatActivity, agudosDb: Int): String {
        val valor = if (agudosDb == 0) {
            activity.getString(R.string.timbre_treble_off)
        } else {
            activity.getString(R.string.timbre_treble_value, agudosDb)
        }
        return activity.getString(R.string.timbre_treble_label, valor)
    }
}
