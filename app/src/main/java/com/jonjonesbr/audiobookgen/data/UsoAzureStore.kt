package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.ContadorUsoAzure
import com.jonjonesbr.audiobookgen.domain.ResumoUsoAzure

/**
 * Persistência local (sincronizada) do contador mensal de caracteres enviados ao Azure Speech.
 * Incrementado apenas em sínteses reais na API (não conta acertos no cache local).
 */
object UsoAzureStore {
    private val trava = Any()

    fun registrar(context: Context, caracteres: Int) {
        if (caracteres <= 0) return
        synchronized(trava) {
            val prefs = AppPrefs(context.applicationContext)
            val (mes, total) = ContadorUsoAzure.somar(
                mesSalvo = prefs.azureUsoMes,
                acumuladoSalvo = prefs.azureUsoCaracteres,
                novosCaracteres = caracteres
            )
            prefs.azureUsoMes = mes
            prefs.azureUsoCaracteres = total
        }
    }

    fun resumo(context: Context): ResumoUsoAzure = synchronized(trava) {
        val prefs = AppPrefs(context.applicationContext)
        ContadorUsoAzure.resumo(
            mesSalvo = prefs.azureUsoMes,
            acumuladoSalvo = prefs.azureUsoCaracteres
        )
    }

    fun zerar(context: Context) {
        synchronized(trava) {
            val prefs = AppPrefs(context.applicationContext)
            prefs.azureUsoMes = ContadorUsoAzure.chaveMes()
            prefs.azureUsoCaracteres = 0L
        }
    }
}
