package com.jonjonesbr.audiobookgen.ui

import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.UsoAzureStore
import com.jonjonesbr.audiobookgen.domain.NivelUsoAzure
import java.text.NumberFormat

/** Exibe o uso mensal estimado de caracteres do Azure Speech e permite zerar o contador local. */
internal class AjustesAzureHelper(private val activity: AppCompatActivity) {
    private val tvUso: TextView = activity.findViewById(R.id.tvAzureUsoMensal)
    private val btnZerar: Button = activity.findViewById(R.id.btnZerarUsoAzure)

    fun configurar() {
        btnZerar.setOnClickListener {
            UsoAzureStore.zerar(activity)
            atualizar()
            Toast.makeText(activity, R.string.toast_azure_uso_zerado, Toast.LENGTH_SHORT).show()
        }
    }

    fun atualizar() {
        val resumo = UsoAzureStore.resumo(activity)
        val formato = NumberFormat.getIntegerInstance()
        val usados = formato.format(resumo.caracteres)
        val limite = formato.format(resumo.limite)
        val textoRes = when (resumo.nivel) {
            NivelUsoAzure.NORMAL -> R.string.azure_uso_mensal
            NivelUsoAzure.PROXIMO_LIMITE -> R.string.azure_uso_mensal_proximo
            NivelUsoAzure.LIMITE_ATINGIDO -> R.string.azure_uso_mensal_limite
        }
        val corRes = when (resumo.nivel) {
            NivelUsoAzure.NORMAL -> R.color.color_on_surface_muted
            NivelUsoAzure.PROXIMO_LIMITE -> R.color.color_on_surface
            NivelUsoAzure.LIMITE_ATINGIDO -> R.color.color_error
        }
        tvUso.text = activity.getString(textoRes, usados, limite, resumo.percentual)
        tvUso.setTextColor(ContextCompat.getColor(activity, corRes))
        btnZerar.isEnabled = resumo.caracteres > 0L
    }
}
