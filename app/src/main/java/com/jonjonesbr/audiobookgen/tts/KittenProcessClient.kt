package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * Cliente IPC do processo `:kitten`.
 */
internal object KittenProcessClient {
    private const val TAG = "KittenProcessClient"
    private const val CONNECT_TIMEOUT_MS = 15_000L
    const val MENSAGEM_PROCESSO_ENCERRADO = "processo :kitten encerrado durante a síntese"

    private val connectionLock = Any()
    @Volatile private var service: IKittenSynthService? = null
    @Volatile private var pending: CompletableDeferred<IKittenSynthService>? = null
    private var activeConnection: ServiceConnection? = null

    @Suppress("LongParameterList", "ReturnCount", "TooGenericExceptionCaught")
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        speed: Float,
        paraReproducao: Boolean = true,
    ): String? {
        val remote = try {
            ensureConnected(context.applicationContext)
        } catch (error: Throwable) {
            return error.message ?: "não foi possível conectar ao motor KittenTTS 2"
        }

        val message = try {
            remote.synthesize(text, voiceId, outputFile.absolutePath, speed, paraReproducao)
        } catch (_: DeadObjectException) {
            clearConnection(context.applicationContext, remote)
            return MENSAGEM_PROCESSO_ENCERRADO
        } catch (error: Throwable) {
            clearConnection(context.applicationContext, remote)
            return error.message ?: "falha na comunicação com o motor KittenTTS 2"
        }

        return message.takeIf { it.isNotEmpty() }
    }

    @Suppress("ReturnCount")
    private suspend fun ensureConnected(appContext: Context): IKittenSynthService {
        service?.takeIf { it.asBinder().isBinderAlive }?.let { return it }

        val deferred: CompletableDeferred<IKittenSynthService>
        var shouldBind = false
        synchronized(connectionLock) {
            service?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            val existing = pending
            if (existing != null && !existing.isCompleted) {
                deferred = existing
            } else {
                deferred = CompletableDeferred()
                pending = deferred
                shouldBind = true
            }
        }

        if (shouldBind) {
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val stub = IKittenSynthService.Stub.asInterface(binder)
                    synchronized(connectionLock) {
                        service = stub
                        if (!deferred.isCompleted) deferred.complete(stub)
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    synchronized(connectionLock) {
                        service = null
                        activeConnection = null
                        if (!deferred.isCompleted) {
                            deferred.completeExceptionally(
                                IllegalStateException("serviço KittenTTS 2 desconectado")
                            )
                        }
                    }
                }
            }
            activeConnection = connection
            val intent = Intent(appContext, KittenSynthService::class.java)
            val bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (!bound) {
                synchronized(connectionLock) {
                    activeConnection = null
                    pending = null
                }
                deferred.completeExceptionally(IllegalStateException("não foi possível iniciar :kitten"))
            }
        }

        return withTimeout(CONNECT_TIMEOUT_MS) { deferred.await() }
    }

    private fun clearConnection(appContext: Context, dead: IKittenSynthService) {
        var toUnbind: ServiceConnection? = null
        synchronized(connectionLock) {
            if (service === dead) {
                service = null
                pending = null
                toUnbind = activeConnection
                activeConnection = null
            }
        }
        toUnbind?.let {
            runCatching { appContext.unbindService(it) }
                .onFailure { err -> Log.w(TAG, "unbind :kitten falhou: ${err.message}") }
        }
    }
}
