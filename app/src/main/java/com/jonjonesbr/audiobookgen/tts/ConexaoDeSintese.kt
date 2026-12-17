package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentName
import android.content.ServiceConnection

/** Vínculos mortos ou recusados também precisam de unbind e de liberar quem espera o serviço. */
internal interface ConexaoDeSintese : ServiceConnection {
    override fun onBindingDied(name: ComponentName?) = onServiceDisconnected(name)
    override fun onNullBinding(name: ComponentName?) = onServiceDisconnected(name)
}
