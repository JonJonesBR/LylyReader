package com.jonjonesbr.audiobookgen.ui

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.service.PreviaDaConversao
import com.jonjonesbr.audiobookgen.util.formatarTempo

/** Cancelar preserva a oferta e não inicia o player. */
internal fun AppCompatActivity.ouvirComPrevia(
    dialogos: DialogosAbertos,
    caminho: String,
    aoCancelar: () -> Unit = {},
    tocar: (Long?) -> Unit,
) {
    val ponto = PreviaDaConversao.ponto(this, caminho)
    if (ponto == null) {
        tocar(null)
        return
    }
    val opcoes = arrayOf(
        getString(R.string.conv_previa_continuar, formatarTempo(ponto.ms)),
        getString(R.string.conv_previa_inicio),
    )
    dialogos.mostrar(
        AlertDialog.Builder(this)
            .setTitle(R.string.conv_previa_escolher)
            .setItems(opcoes) { _, indice ->
                tocar(PreviaDaConversao.escolher(this, caminho, ponto, continuar = indice == 0))
            }
            .setNegativeButton(R.string.btn_cancelar) { _, _ -> aoCancelar() }
            .setOnCancelListener { aoCancelar() }
    )
}
