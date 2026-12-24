package com.jonjonesbr.audiobookgen.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R

/** Página do Google TTS na loja: o motor que o app mais usa para vozes do sistema. */
private const val URI_LOJA_MOTOR_TTS = "market://details?id=com.google.android.tts"

/** Sem motor de voz no aparelho: oferece abrir a loja para instalar um. Sem loja, só avisa. */
internal fun avisarSemMotorDeVoz(activity: AppCompatActivity) {
    activity.mostrarDialogo(
        AlertDialog.Builder(activity)
            .setMessage(R.string.erro_nenhum_motor_tts)
            .setPositiveButton(R.string.btn_abrir_loja) { _, _ -> abrirLojaDoMotorDeVoz(activity) }
            .setNegativeButton(android.R.string.cancel, null)
    )
}

private fun abrirLojaDoMotorDeVoz(activity: AppCompatActivity) {
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(URI_LOJA_MOTOR_TTS)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(activity, R.string.toast_sem_loja_de_apps, Toast.LENGTH_LONG).show()
    }
}
