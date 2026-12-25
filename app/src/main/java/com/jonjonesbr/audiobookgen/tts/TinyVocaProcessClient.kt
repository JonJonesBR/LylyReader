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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/** Cliente IPC serial do motor nativo TinyVoca, que roda no processo :tinyvoca. */
object TinyVocaProcessClient : ClienteDeProcessoIsolado {
    /** Mensagem devolvida quando o processo :tinyvoca morre no meio da síntese (o motor de voz tenta de novo). */
    const val MENSAGEM_PROCESSO_ENCERRADO = "o processo isolado do TinyVoca foi encerrado durante a síntese"

    private const val TAG = "TinyVocaProcessClient"
    private const val BIND_TIMEOUT_MS = 15_000L
    private const val LIMITE_LENTO_MS = 30_000L
    private val bindMutex = Mutex()
    private val synthSemaphore = Semaphore(1)

    @Volatile private var service: ITinyVocaSynthService? = null
    @Volatile private var connection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(":tinyvoca", ::extrairConexaoOciosa)

    override fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    /** Devolve null em caso de sucesso, ou a mensagem de erro. */
    suspend fun synthesize(context: Context, text: String, voiceId: String, output: File, speed: Float): String? {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val inicio = System.currentTimeMillis()
            val svc = ensureBound(appContext) ?: return "não foi possível conectar ao processo TinyVoca"
            sintetizarConectado(appContext, svc, text, voiceId, output, speed, inicio)
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun sintetizarConectado(
        appContext: Context,
        svc: ITinyVocaSynthService,
        text: String,
        voiceId: String,
        output: File,
        speed: Float,
        inicio: Long
    ): String? = try {
        synthSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                // Lido depois do semáforo, logo antes do IPC, para não usar um valor velho da espera.
                val paraReproducao = GuidedReadingService.ativo
                svc.synthesize(text, voiceId, output.absolutePath, speed, paraReproducao)
                    .ifBlank { null }
            }
        }.also {
            // Registro para diagnosticar travas intermitentes: síntese normal leva poucos segundos.
            val duracao = System.currentTimeMillis() - inicio
            if (duracao >= LIMITE_LENTO_MS) {
                Log.w(TAG, "Síntese TinyVoca lenta: ${duracao} ms (${text.length} chars, voz=$voiceId)")
                com.jonjonesbr.audiobookgen.util.CrashLogWriter.log(
                    null, "tinyvoca_lento", "duração=${duracao} ms, chars=${text.length}, voz=$voiceId"
                )
            }
        }
    } catch (error: DeadObjectException) {
        Log.e(TAG, "TinyVoca process died during synthesis; the app process remains alive", error)
        soltarConexao(appContext, svc)
        MENSAGEM_PROCESSO_ENCERRADO
    } catch (error: RemoteException) {
        Log.e(TAG, "TinyVoca IPC failed: ${error.message}", error)
        "erro de IPC com o serviço TinyVoca: ${error.message}"
    }

    private suspend fun ensureBound(context: Context): ITinyVocaSynthService? {
        service?.let { return it }
        return bindMutex.withLock {
            service?.let { return@withLock it }
            withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val conn = object : ConexaoDeSintese {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            val connected = ITinyVocaSynthService.Stub.asInterface(binder)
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
                        Intent(context, TinyVocaSynthService::class.java),
                        conn,
                        Context.BIND_AUTO_CREATE or Context.BIND_ABOVE_CLIENT
                    )
                    if (!bound) {
                        connection = null
                        if (continuation.isActive) continuation.resume(null)
                    }
                    continuation.invokeOnCancellation {
                        runCatching { context.unbindService(conn) }
                        // O tempo pode esgotar logo depois de onServiceConnected: não deixa o binder desfeito em cache.
                        synchronized(this@TinyVocaProcessClient) {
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

    /** O processo morreu: solta o vínculo antigo, para a próxima síntese ligar de novo sem acumular vínculos. */
    private fun soltarConexao(appContext: Context, morto: ITinyVocaSynthService) {
        var antiga: ServiceConnection? = null
        synchronized(this) {
            if (service !== morto) return
            service = null
            antiga = connection
            connection = null
        }
        antiga?.let { conn -> runCatching { appContext.unbindService(conn) } }
    }

    /** O sistema avisou que o processo caiu: desfaz este vínculo em vez de deixá-lo religar sozinho. */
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
