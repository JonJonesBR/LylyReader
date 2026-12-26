package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.PlayerState
import com.jonjonesbr.audiobookgen.domain.tempoRestanteAudio
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit

/** Usa os estados do player, sem iniciar outro relógio. A barra de posição continua no tempo original. */
internal fun View.atualizarPrevisaoMiniPlayer(estado: PlayerState, agoraMs: Long = System.currentTimeMillis()) {
    val campo = findViewById<TextView>(R.id.miniPlayerRestante)
    val tempos = tempoRestanteAudio(estado)
    campo.isVisible = tempos != null
    if (tempos == null) return

    val texto = buildString {
        tempos.capituloMs?.let {
            appendLine(context.getString(R.string.mini_player_restante_capitulo, context.tempoDeEscuta(it)))
        }
        val audio = context.getString(R.string.mini_player_restante_audio, context.tempoDeEscuta(tempos.audioMs))
        if (estado.isPlaying) {
            val fim = context.horarioDoFim(agoraMs, tempos.audioMs)
            append(context.getString(R.string.mini_player_previsao, audio, fim))
        } else {
            append(audio)
        }
    }
    if (campo.text != texto) campo.text = texto
}

/** Arredonda para cima para nunca mostrar zero enquanto o áudio ainda toca. */
private fun Context.tempoDeEscuta(ms: Long): String {
    if (ms < TimeUnit.MINUTES.toMillis(1)) {
        return getString(R.string.stats_tempo_segundos, TimeUnit.MILLISECONDS.toSeconds(ms - 1) + 1)
    }
    val totalMinutos = TimeUnit.MILLISECONDS.toMinutes(ms - 1) + 1
    val horas = TimeUnit.MINUTES.toHours(totalMinutos)
    val minutos = totalMinutos - TimeUnit.HOURS.toMinutes(horas)
    return when {
        horas == 0L -> getString(R.string.stats_tempo_minutos, minutos)
        minutos == 0L -> getString(R.string.sleep_timer_chip_horas, horas)
        else -> getString(R.string.stats_tempo_horas_minutos, horas, minutos)
    }
}

private fun Context.horarioDoFim(agoraMs: Long, restanteMs: Long): String {
    val agora = Instant.ofEpochMilli(agoraMs).atZone(ZoneId.systemDefault())
    val fim = Date(agoraMs + restanteMs)
    val hora = DateFormat.getTimeFormat(this).format(fim)
    if (fim.toInstant().atZone(agora.zone).toLocalDate() == agora.toLocalDate()) return hora
    return getString(R.string.mini_player_data_hora, DateFormat.getDateFormat(this).format(fim), hora)
}
