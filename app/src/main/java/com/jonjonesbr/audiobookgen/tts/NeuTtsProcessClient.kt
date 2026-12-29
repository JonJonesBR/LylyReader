package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/** Cliente IPC serial do motor nativo NeuTTS Mini 1, que roda no processo `:neutts`. */
object NeuTtsProcessClient : ClienteDeProcessoIsolado {
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do NeuTTS foi encerrado durante a síntese"

    private const val TAG = "NeuTtsProcessClient"
    private const val BIND_TIMEOUT_MS = 15_000L
    private const val LIMITE_LENTO_MS = 30_000L
    private val bindMutex = Mutex()
    private val synthSemaphore = Semaphore(1)

    @Volatile private var service: INeuTtsSynthService? = null
    @Volatile private var connection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(":neutts", ::extrairConexaoOciosa)

    data class ResultadoClonagemIpc(val erro: String? = null, val avisosBitmask: Int = 0)

    override fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File): String? {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val inicio = System.currentTimeMillis()
            val svc = ensureBound(appContext) ?: return "não foi possível conectar ao processo NeuTTS"
            sintetizarConectado(appContext, svc, text, voiceId, output, inicio)
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    /** Cria um perfil `.mtv` no processo `:neutts` usando o encoder de voz GGUF. */
    suspend fun createVoice(
        context: Context,
        wav24k: File,
        transcript: String,
        language: String,
        outputMtv: File,
    ): ResultadoClonagemIpc {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val svc = ensureBound(appContext)
                ?: return ResultadoClonagemIpc(erro = "não foi possível conectar ao processo NeuTTS")
            criarVozConectado(appContext, svc, wav24k, transcript, language, outputMtv)
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun sintetizarConectado(
        appContext: Context,
        svc: INeuTtsSynthService,
        text: String,
        voiceId: String,
        output: File,
        inicio: Long,
    ): String? = try {
        val resposta = synthSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                val paraReproducao = GuidedReadingService.ativo
                svc.synthesize(text, voiceId, output.absolutePath, paraReproducao)
            }
        }
        val duracao = System.currentTimeMillis() - inicio
        if (duracao >= LIMITE_LENTO_MS) {
            Log.w(TAG, "Síntese NeuTTS lenta: $duracao ms (${text.length} chars, voz=$voiceId)")
            CrashLogWriter.log(
                null, "neutts_lento", "duração=$duracao ms, chars=${text.length}, voz=$voiceId"
            )
        }
        resposta.removePrefix(NeuTtsSynthService.PREFIXO_ERRO).ifBlank { null }
    } catch (error: DeadObjectException) {
        Log.e(TAG, "NeuTTS process died during synthesis; the app process remains alive", error)
        soltarConexao(appContext, svc)
        MENSAGEM_PROCESSO_ENCERRADO
    } catch (error: RemoteException) {
        Log.e(TAG, "NeuTTS IPC failed: ${error.message}", error)
        "erro de IPC com o serviço NeuTTS: ${error.message}"
    }

    @Suppress("LongParameterList")
    private suspend fun criarVozConectado(
        appContext: Context,
        svc: INeuTtsSynthService,
        wav24k: File,
        transcript: String,
        language: String,
        outputMtv: File,
    ): ResultadoClonagemIpc = try {
        val resposta = synthSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                svc.createVoice(wav24k.absolutePath, transcript, language, outputMtv.absolutePath, false)
            }
        }
        when {
            resposta.isBlank() -> ResultadoClonagemIpc()
            resposta.startsWith(NeuTtsSynthService.PREFIXO_AVISO) -> {
                val mascara = resposta.removePrefix(NeuTtsSynthService.PREFIXO_AVISO).toIntOrNull() ?: 0
                ResultadoClonagemIpc(avisosBitmask = mascara)
            }
            else -> ResultadoClonagemIpc(erro = resposta.removePrefix(NeuTtsSynthService.PREFIXO_ERRO))
        }
    } catch (error: DeadObjectException) {
        Log.e(TAG, "NeuTTS process died during voice cloning", error)
        soltarConexao(appContext, svc)
        ResultadoClonagemIpc(erro = MENSAGEM_PROCESSO_ENCERRADO)
    } catch (error: RemoteException) {
        Log.e(TAG, "NeuTTS voice cloning IPC failed: ${error.message}", error)
        ResultadoClonagemIpc(erro = "erro de IPC com o serviço NeuTTS: ${error.message}")
    }

    private suspend fun ensureBound(context: Context): INeuTtsSynthService? {
        service?.let { return it }
        return bindMutex.withLock {
            service?.let { return@withLock it }
            withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val conn = object : ConexaoDeSintese {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            val connected = INeuTtsSynthService.Stub.asInterface(binder)
                            service = connected
                            if (continuation.isActive) continuation.resume(connected)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            aoDesconectar(context, this)
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                    connection = conn
                    val bound = context.bindService(
                        Intent(context, NeuTtsSynthService::class.java),
                        conn,
                        Context.BIND_AUTO_CREATE or Context.BIND_ABOVE_CLIENT,
                    )
                    if (!bound) {
                        connection = null
                        if (continuation.isActive) continuation.resume(null)
                    }
                    continuation.invokeOnCancellation {
                        runCatching { context.unbindService(conn) }
                        synchronized(this@NeuTtsProcessClient) {
                            if (connection === conn) {
                                connection = null
                                service = null
                            }
                        }
                    }
                }
            }
        }
    }

    private fun soltarConexao(appContext: Context, morto: INeuTtsSynthService) {
        var antiga: ServiceConnection? = null
        synchronized(this) {
            if (service !== morto) return
            service = null
            antiga = connection
            connection = null
        }
        antiga?.let { conn -> runCatching { appContext.unbindService(conn) } }
    }

    private fun aoDesconectar(appContext: Context, conn: ServiceConnection) {
        synchronized(this) {
            if (connection === conn) {
                service = null
                connection = null
            }
        }
        runCatching { appContext.unbindService(conn) }
    }

    private fun extrairConexaoOciosa(): ServiceConnection? = synchronized(this) {
        val antiga = connection
        service = null
        connection = null
        antiga
    }
}
