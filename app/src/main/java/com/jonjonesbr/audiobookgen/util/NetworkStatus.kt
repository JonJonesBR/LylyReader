package com.jonjonesbr.audiobookgen.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.jonjonesbr.audiobookgen.tts.MotorTts

/**
 * Checagem de conectividade usada ANTES de iniciar operações que dependem de motores
 * TTS online (Edge/Gemini/Azure/OpenAI/ElevenLabs). Motores offline não são bloqueados.
 */
object NetworkStatus {

    fun engineRequiresNetwork(engine: String): Boolean = MotorTts.deId(engine)?.exigeRede ?: true

    /** True quando a rede ativa é Wi-Fi. Indeterminado (sem ConnectivityManager) = true,
     * para não assustar o usuário com aviso desnecessário. */
    fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /** True quando a rede ativa é tarifada (dados móveis). Indeterminado = true, para não baixar sem saber. */
    fun isMetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return cm.isActiveNetworkMetered
    }

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            // Sem como checar: assume online e deixa a operação falhar com o erro real.
            ?: return true
        return cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
