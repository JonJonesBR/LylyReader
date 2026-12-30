package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Síntese MOSS isolada para proteger o player e a interface de falhas do ONNX Runtime. */
class MossSynthService : Service() {
    private val lock = ReentrantLock()
    private val activeCalls = AtomicInteger(0)
    private var model: MossNative? = null
    private var modelPacoteId: String? = null
    private val foreground = PrimeiroPlanoDoMotor(this, NOTIFICATION_ID)
    private val alivio = AlivioOciosoDeMotor(lock, activeCalls) {
        if (model != null) {
            fecharModelo()
            Log.i(TAG, "Modelo MOSS ocioso liberado para devolver memória")
        }
    }

    private val binder = object : IMossSynthService.Stub() {
        @Suppress("TooGenericExceptionCaught")
        override fun synthesize(text: String, voiceId: String, outPath: String, paraReproducao: Boolean): String {
            activeCalls.incrementAndGet()
            foreground.comecar(paraReproducao)
            val cancelarVigia = vigiarSintese(this@MossSynthService)
            return try {
                lock.withLock { comPrioridadeDeSintese { gerar(text, voiceId, File(outPath)) } }
                ""
            } catch (error: Throwable) {
                Log.e(TAG, "MOSS synthesis failed (voice=$voiceId)", error)
                lock.withLock { fecharModelo() }
                error.message ?: "erro na síntese MOSS"
            } finally {
                cancelarVigia()
                foreground.terminar()
                if (activeCalls.decrementAndGet() == 0) {
                    lock.withLock { if (model != null) alivio.agendar() }
                }
            }
        }
    }

    private fun gerar(text: String, voiceId: String, output: File) {
        alivio.cancelar()
        output.parentFile?.mkdirs()
        if (textoSemFala(text)) {
            output.writeBytes(SilentWav.bytes(SILENCE_MS))
            return
        }
        check(MossModelManager.isProntoParaVoz(this, voiceId)) { "Voz MOSS PT-BR indisponível" }
        val pacoteId = MossVozes.pacoteDaVoz(voiceId)
        val atual = model
        val native = if (atual != null && modelPacoteId == pacoteId) {
            atual
        } else {
            fecharModelo()
            MossNative(MossModelManager.prepararPasta(this, pacoteId).absolutePath).also {
                model = it
                modelPacoteId = pacoteId
            }
        }
        val pcm = native.synthesize(text, voiceId)
        require(pcm.isNotEmpty()) { "MOSS não gerou áudio" }
        GravadorWavMono(output, MossVozes.SAMPLE_RATE).use { writer ->
            writer.escrever(pcm)
            writer.finalizar()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        foreground.aoTimeout()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        alivio.aoTrimMemory(level)
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        alivio.liberarSeOciosoAgora()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        foreground.encerrar()
        alivio.cancelar()
        lock.withLock { fecharModelo() }
        super.onDestroy()
    }

    private fun fecharModelo() {
        runCatching { model?.close() }
        model = null
        modelPacoteId = null
    }

    private companion object {
        const val TAG = "MossSynthService"
        const val NOTIFICATION_ID = 2012
        const val SILENCE_MS = 400
    }
}
