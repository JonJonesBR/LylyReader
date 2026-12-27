package com.jonjonesbr.audiobookgen.tts

import com.jonjonesbr.audiobookgen.tts.ISupertonicSynthService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * Cliente que delega a síntese de vozes ONNX nativas (Supertonic) ao processo
 * isolado [SupertonicSynthService].
 *
 * Mantém uma única conexão viva e a reutiliza entre chamadas (o nativo permanece
 * inicializado no processo filho). Se o processo filho abortar (crash nativo do ONNX
 * Runtime), a chamada IPC lança DeadObjectException — tratada como falha limpa, sem
 * derrubar o app principal. A próxima chamada reconecta a um processo novo.
 */
object SupertonicProcessClient : ClienteDeProcessoIsolado {
    private const val TAG = "SupertonicProcClient"
    private const val BIND_TIMEOUT_MS = 15_000L

    private val bindMutex = Mutex()

    // Uma vaga só (sequencial): a thread-safety do backend nativo do Supertonic para chamadas concorrentes
    // nunca foi validada em device, então a opção de duas vagas saiu da tela.
    private val synthSemaphoreUnico = Semaphore(1)

    @Volatile private var service: ISupertonicSynthService? = null
    @Volatile private var connection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(":supertonic", ::extrairConexaoOciosa)

    override fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    /** Sintetiza no processo isolado. Retorna `null` em sucesso, ou o motivo da falha. */
    @Suppress("LongParameterList")
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        ritmo: Int? = null,
        passos: Int? = null
    ): String? {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val svc = ensureBound(appContext) ?: run {
                Log.e(TAG, "Could not bind to isolated Supertonic process")
                return "não foi possível conectar ao processo isolado (:supertonic)"
            }
            val prefs = com.jonjonesbr.audiobookgen.data.AppPrefs(appContext)
            sintetizarConectado(
                appContext, svc, text, voiceId, outputFile, ritmo ?: prefs.ritmo, passos ?: prefs.supertonicSteps
            )
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun sintetizarConectado(
        appContext: Context,
        svc: ISupertonicSynthService,
        text: String,
        voiceId: String,
        outputFile: File,
        ritmoEfetivo: Int,
        passos: Int
    ): String? = try {
        synthSemaphoreUnico.withPermit {
            withContext(Dispatchers.IO) {
                // rb-37: lido após o semáforo, logo antes do IPC, para não usar valor velho.
                val paraReproducao = GuidedReadingService.ativo
                publicarWavSupertonic(outputFile) { temp ->
                    svc.synthesize(text, voiceId, temp.absolutePath, paraReproducao, ritmoEfetivo, passos)
                        .ifBlank { null }
                }
            }
        }
    } catch (e: IOException) {
        Log.e(TAG, "Falha ao gravar WAV do Supertonic", e)
        "falha ao gravar WAV do Supertonic: ${e.message}"
    } catch (e: DeadObjectException) {
        Log.e(TAG, "Isolated Supertonic process died during synthesis (contained — app safe)", e)
        soltarConexao(appContext, svc)
        "o processo isolado morreu durante a síntese (crash nativo — provavelmente falta de memória)"
    } catch (e: RemoteException) {
        Log.e(TAG, "Supertonic IPC error: ${e.message}", e)
        "erro de IPC com o processo isolado: ${e.message}"
    }

    // Serializado à parte da síntese em si (mesmo motivo do SherpaProcessClient): com até 2
    // chamadas concorrentes, duas poderiam ver `service == null` ao mesmo tempo e disparar
    // bindService() em duplicidade sem essa exclusão.
    private suspend fun ensureBound(appContext: Context): ISupertonicSynthService? {
        service?.let { return it }
        return bindMutex.withLock {
            service?.let { return@withLock it }
            withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val conn = object : ConexaoDeSintese {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            val s = ISupertonicSynthService.Stub.asInterface(binder)
                            service = s
                            if (cont.isActive) cont.resume(s)
                        }
                        override fun onServiceDisconnected(name: ComponentName?) {
                            // Processo filho morreu — invalida para forçar rebind na próxima chamada.
                            aoDesconectar(appContext, this)
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                    connection = conn
                    val intent = Intent(appContext, SupertonicSynthService::class.java)
                    // BIND_ABOVE_CLIENT: mesmo tratamento do SherpaProcessClient (sinal padrão
                    // do Android pra tratar a prioridade do processo auxiliar como pelo menos
                    // igual à do cliente) — sozinho NÃO resolveu o congelamento do MIUI no
                    // Sherpa (o foreground service em SupertonicSynthService é o que resolve
                    // de verdade), mas mantido pelo mesmo motivo: sinal correto pro sistema,
                    // sem custo adicional.
                    val bound = appContext.bindService(
                        intent, conn, Context.BIND_AUTO_CREATE or Context.BIND_ABOVE_CLIENT
                    )
                    if (!bound) {
                        connection = null
                        if (cont.isActive) cont.resume(null)
                    }
                    cont.invokeOnCancellation {
                        runCatching { appContext.unbindService(conn) }
                        // O tempo pode esgotar logo depois de onServiceConnected: não deixa o binder desfeito em cache.
                        synchronized(this@SupertonicProcessClient) {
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
    private fun soltarConexao(appContext: Context, morto: ISupertonicSynthService) {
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
