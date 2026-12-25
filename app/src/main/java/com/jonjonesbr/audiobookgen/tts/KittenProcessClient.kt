package com.jonjonesbr.audiobookgen.tts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.util.Log
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * Cliente IPC do processo `:kitten`.
 */
internal object KittenProcessClient : ClienteDeProcessoIsolado {
    private const val TAG = "KittenProcessClient"
    private const val CONNECT_TIMEOUT_MS = 15_000L
    const val MENSAGEM_PROCESSO_ENCERRADO = "processo :kitten encerrado durante a síntese"

    private val connectionLock = Any()
    @Volatile private var service: IKittenSynthService? = null
    @Volatile private var pending: CompletableDeferred<IKittenSynthService>? = null
    @Volatile private var activeConnection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(":kitten", ::extrairConexaoOciosa)

    override fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    @Suppress("LongParameterList", "ReturnCount", "TooGenericExceptionCaught")
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        speed: Float,
    ): String? {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val remote = try {
                ensureConnected(appContext)
            } catch (error: Throwable) {
                return error.message ?: "não foi possível conectar ao motor KittenTTS 2"
            }

            val message = try {
                // Primeiro plano de reprodução só com a leitura guiada ativa; a geração de audiobook usa dataSync
                // (igual aos outros motores). Lido logo antes do IPC, para não usar um valor velho.
                val paraReproducao = GuidedReadingService.ativo
                remote.synthesize(text, voiceId, outputFile.absolutePath, speed, paraReproducao)
            } catch (_: DeadObjectException) {
                clearConnection(appContext, remote)
                return MENSAGEM_PROCESSO_ENCERRADO
            } catch (error: Throwable) {
                clearConnection(appContext, remote)
                return error.message ?: "falha na comunicação com o motor KittenTTS 2"
            }

            message.takeIf { it.isNotEmpty() }
        } finally {
            vinculoOcioso.terminar(appContext)
        }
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
            val connection = object : ConexaoDeSintese {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val stub = IKittenSynthService.Stub.asInterface(binder)
                    synchronized(connectionLock) {
                        service = stub
                        if (!deferred.isCompleted) deferred.complete(stub)
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    aoDesconectar(appContext, this, deferred)
                }
            }
            synchronized(connectionLock) { activeConnection = connection }
            val intent = Intent(appContext, KittenSynthService::class.java)
            val bound = appContext.bindService(
                intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_ABOVE_CLIENT
            )
            if (!bound) {
                synchronized(connectionLock) {
                    activeConnection = null
                    pending = null
                }
                deferred.completeExceptionally(IllegalStateException("não foi possível iniciar :kitten"))
            }
        }

        return try {
            withTimeout(CONNECT_TIMEOUT_MS) { deferred.await() }
        } catch (timeout: TimeoutCancellationException) {
            desistirDaConexao(appContext, deferred)
            throw timeout
        }
    }

    /** Processo morto: desfaz o vínculo antigo; a próxima síntese liga de novo, sem acumular vínculos. */
    private fun aoDesconectar(
        appContext: Context,
        connection: ServiceConnection,
        deferred: CompletableDeferred<IKittenSynthService>,
    ) {
        var desfazer = false
        synchronized(connectionLock) {
            service = null
            if (pending === deferred) pending = null
            if (activeConnection === connection) {
                activeConnection = null
                desfazer = true
            }
            if (!deferred.isCompleted) {
                deferred.completeExceptionally(IllegalStateException("serviço KittenTTS 2 desconectado"))
            }
        }
        if (desfazer) desfazerVinculo(appContext, connection)
    }

    /** Tempo esgotado: sem isto a espera ficava presa e toda síntese seguinte esperava o mesmo vínculo morto. */
    private fun desistirDaConexao(appContext: Context, deferred: CompletableDeferred<IKittenSynthService>) {
        var toUnbind: ServiceConnection? = null
        synchronized(connectionLock) {
            if (pending !== deferred || deferred.isCompleted) return
            pending = null
            toUnbind = activeConnection
            activeConnection = null
            deferred.completeExceptionally(IllegalStateException("tempo esgotado ao conectar ao :kitten"))
        }
        toUnbind?.let { desfazerVinculo(appContext, it) }
    }

    private fun desfazerVinculo(appContext: Context, connection: ServiceConnection) {
        runCatching { appContext.unbindService(connection) }
            .onFailure { err -> Log.w(TAG, "unbind :kitten falhou: ${err.message}") }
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
        toUnbind?.let { desfazerVinculo(appContext, it) }
    }

    private fun extrairConexaoOciosa(): ServiceConnection? = synchronized(connectionLock) {
        val antiga = activeConnection
        service = null
        pending = null
        activeConnection = null
        antiga
    }
}
