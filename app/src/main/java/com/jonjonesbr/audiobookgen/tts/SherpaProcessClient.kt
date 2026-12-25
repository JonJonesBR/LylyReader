package com.jonjonesbr.audiobookgen.tts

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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import java.io.File
import kotlin.coroutines.resume

/**
 * Cliente que delega a síntese do motor Kokoro (Sherpa-ONNX) ao processo isolado
 * [SherpaSynthService] (`:sherpa`). Espelho do [SupertonicProcessClient] (RN-2 do
 * PLANO_MELHORIAS_V6).
 *
 * Mantém uma única conexão viva e a reutiliza entre chamadas (a sessão ORT do nativo
 * permanece inicializada no processo filho). Se o processo filho abortar (crash nativo do
 * ONNX Runtime), a chamada IPC lança DeadObjectException — tratada como falha limpa, sem
 * derrubar o app principal. A próxima chamada reconecta a um processo novo.
 */
object SherpaProcessClient : ClienteDeProcessoIsolado {
    private const val TAG = "SherpaProcClient"
    private const val BIND_TIMEOUT_MS = 15_000L

    // Até 2 sínteses concorrentes no :sherpa: Session.Run() do ONNX Runtime é documentado
    // thread-safe para chamadas concorrentes na MESMA sessão (pesos compartilhados, sem
    // duplicar memória) — validado empiricamente em device real (investigação de fluidez da
    // guiada kokoro, 2026-09-04): 2 chamadas concorrentes vs sequenciais, mesmo texto, sem
    // crash, WAV correto (duração ~idêntica), ~1,66x de speedup de parede reproduzido em 2
    // rodadas independentes (ver HISTORICO_MELHORIAS.md, ciclo V6). O bind/reconexão em si
    // segue serializado por [bindMutex] — só a chamada AIDL de síntese em si roda concorrente.
    //
    // A entrada serializada permite reservar as duas vagas juntas no modo reduzido.
    private val entrada = Mutex()
    private val vagas = Semaphore(2)
    private val bindMutex = Mutex()

    @Volatile private var service: ISherpaSynthService? = null
    @Volatile private var connection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(":sherpa", ::extrairConexaoOciosa)

    override fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    /** Sintetiza no processo isolado. Retorna `null` em sucesso, ou o motivo da falha. */
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        ritmo: Int? = null
    ): String? {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(this, appContext)
        return try {
            val svc = ensureBound(appContext) ?: run {
                Log.e(TAG, "Could not bind to isolated Sherpa process")
                return "não foi possível conectar ao processo isolado (:sherpa)"
            }
            val prefs = com.jonjonesbr.audiobookgen.data.AppPrefs(appContext)
            val reduzido = prefs.paralelismoKokoroReduzido
            val ritmoEfetivo = ritmo ?: prefs.ritmo
            sintetizarConectado(appContext, svc, text, voiceId, outputFile, reduzido, ritmoEfetivo)
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun sintetizarConectado(
        appContext: Context,
        svc: ISherpaSynthService,
        text: String,
        voiceId: String,
        outputFile: File,
        reduzido: Boolean,
        ritmoEfetivo: Int
    ): String? = try {
        comVagas(reduzido) {
            withContext(Dispatchers.IO) {
                // rb-37: lido após o semáforo, logo antes do IPC, para não usar valor velho.
                val paraReproducao = GuidedReadingService.ativo
                svc.synthesize(text, voiceId, outputFile.absolutePath, paraReproducao, ritmoEfetivo)
                    .ifBlank { null }
            }
        }
    } catch (e: DeadObjectException) {
        Log.e(TAG, "Isolated Sherpa process died during synthesis (contained — app safe)", e)
        soltarConexao(appContext, svc)
        "o processo isolado morreu durante a síntese (crash nativo — provavelmente falta de memória)"
    } catch (e: RemoteException) {
        Log.e(TAG, "Sherpa IPC error: ${e.message}", e)
        "erro de IPC com o processo isolado: ${e.message}"
    }

    private suspend fun comVagas(reduzido: Boolean, sintetizar: suspend () -> String?): String? {
        entrada.withLock {
            vagas.acquire()
            try {
                if (reduzido) vagas.acquire()
            } catch (e: kotlinx.coroutines.CancellationException) {
                vagas.release()
                throw e
            }
        }
        return try {
            sintetizar()
        } finally {
            vagas.release()
            if (reduzido) vagas.release()
        }
    }

    // Serializado à parte da síntese em si: com até 2 chamadas concorrentes, duas poderiam
    // ver `service == null` ao mesmo tempo (ex.: as 2 primeiras orações do primeiro parágrafo
    // guiado) e disparar bindService() em duplicidade sem essa exclusão. Dupla checagem:
    // reconfirma `service` depois de obter o lock, caso outra chamada já tenha conectado
    // enquanto esta esperava.
    private suspend fun ensureBound(appContext: Context): ISherpaSynthService? {
        service?.let { return it }
        return bindMutex.withLock {
            service?.let { return@withLock it }
            withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val conn = object : ConexaoDeSintese {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            val s = ISherpaSynthService.Stub.asInterface(binder)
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
                    val intent = Intent(appContext, SherpaSynthService::class.java)
                    // BIND_ABOVE_CLIENT: pede ao sistema pra tratar a importância/oom_adj do
                    // processo :sherpa como pelo menos igual à do processo chamador (que
                    // normalmente está com foreground service ativo tocando áudio). Achado real
                    // em device (2026-09-16, via dumpsys/logcat): o gerenciador de processos em
                    // segundo plano do MIUI ("SmartPower", separado da otimização de bateria
                    // padrão do Android — confirmado com o app JÁ isento da whitelist padrão)
                    // classifica :sherpa como "invisible" assim que ele nasce (sem UI própria) e
                    // congela/mata o processo NO MEIO de uma síntese em andamento — não é falta
                    // de memória (ApplicationExitInfo mostrava reason=EXIT_SELF status=255, sem
                    // trace nativo nenhum; o binder falhava com "sent binder code 1 ... to frozen
                    // apps" ANTES da morte). BIND_ABOVE_CLIENT é o sinal padrão do Android pra
                    // esse exato cenário (processo auxiliar sem UI que precisa da prioridade do
                    // cliente que o está usando).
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
                        synchronized(this@SherpaProcessClient) {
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
    private fun soltarConexao(appContext: Context, morto: ISherpaSynthService) {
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
