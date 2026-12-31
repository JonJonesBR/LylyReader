package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.IInterface
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class VinculoDeProcessoTest {

    private val contexto = mockk<Context>(relaxed = true)
    private val servico = mockk<IInterface>(relaxed = true)
    private val conexoes = mutableListOf<ServiceConnection>()

    @Before
    fun preparar() {
        // Vivo: assim um serviço guardado por engano seria reaproveitado e o teste acusaria.
        every { servico.asBinder().isBinderAlive } returns true
    }

    private fun criarVinculo(): VinculoDeProcesso<IInterface> = VinculoDeProcesso(
        processo = ":teste",
        servico = Service::class.java,
        converter = { servico },
        tempoLimiteMs = TEMPO_CURTO_MS,
        criarIntent = { mockk<Intent>(relaxed = true) },
    )

    private fun simularBind() {
        every { contexto.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) } answers {
            conexoes += secondArg<ServiceConnection>()
            true
        }
    }

    @Test
    fun tempoEsgotadoDevolveNuloEDesfazOVinculo() {
        simularBind()
        val vinculo = criarVinculo()

        val ligado = runBlocking { vinculo.garantirLigado(contexto) }

        assertNull(ligado)
        verify(exactly = 1) { contexto.unbindService(conexoes[0]) }
    }

    @Test
    fun proximaChamadaLigaDeNovoAposTempoEsgotado() {
        simularBind()
        val vinculo = criarVinculo()

        runBlocking {
            vinculo.garantirLigado(contexto)
            vinculo.garantirLigado(contexto)
        }

        assertEquals(2, conexoes.size)
    }

    @Test
    fun onServiceConnectedAtrasadoDoVinculoAbandonadoNaoEGuardado() {
        simularBind()
        val vinculo = criarVinculo()
        runBlocking { vinculo.garantirLigado(contexto) }

        // Chega depois do tempo esgotado: não pode virar o serviço guardado.
        conexoes[0].onServiceConnected(mockk<ComponentName>(relaxed = true), mockk<IBinder>(relaxed = true))
        val depois = runBlocking { vinculo.garantirLigado(contexto) }

        assertNull(depois)
        assertEquals(2, conexoes.size)
    }

    @Test
    fun cancelamentoDuranteOBindDesfazOVinculoRecemFeito() {
        val vinculo = criarVinculo()
        // Como no sistema: o vínculo só existe depois que o bind termina; um unbind antes disso não desfaz nada.
        val vivos = mutableSetOf<ServiceConnection>()
        every { contexto.unbindService(any()) } answers {
            vivos.remove(firstArg<ServiceConnection>())
            Unit
        }
        runBlocking {
            lateinit var espera: Job
            every { contexto.bindService(any<Intent>(), any<ServiceConnection>(), any<Int>()) } answers {
                espera.cancel()
                vivos += secondArg<ServiceConnection>()
                conexoes += secondArg<ServiceConnection>()
                true
            }
            espera = launch(start = CoroutineStart.LAZY) { vinculo.garantirLigado(contexto) }
            espera.join()
        }

        assertEquals(1, conexoes.size)
        assertEquals(emptySet<ServiceConnection>(), vivos)
    }

    private companion object {
        const val TEMPO_CURTO_MS = 50L
    }
}
