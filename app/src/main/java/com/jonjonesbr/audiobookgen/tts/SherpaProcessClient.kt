package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.os.DeadObjectException
import android.os.RemoteException
import android.util.Log
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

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
internal object SherpaProcessClient : ClienteDeProcessoIsolado {
    private const val TAG = "SherpaProcClient"

    // Até 2 sínteses concorrentes no :sherpa: Session.Run() do ONNX Runtime é documentado
    // thread-safe para chamadas concorrentes na MESMA sessão (pesos compartilhados, sem
    // duplicar memória) — validado empiricamente em device real (investigação de fluidez da
    // guiada kokoro, 2026-09-04): 2 chamadas concorrentes vs sequenciais, mesmo texto, sem
    // crash, WAV correto (duração ~idêntica), ~1,66x de speedup de parede reproduzido em 2
    // rodadas independentes (ver HISTORICO_MELHORIAS.md, ciclo V6). O bind/reconexão em si
    // segue serializado pelo VinculoDeProcesso — só a chamada AIDL de síntese roda concorrente.
    //
    // A entrada serializada permite reservar as duas vagas juntas no modo reduzido.
    private val entrada = Mutex()
    private val vagas = Semaphore(2)

    private val vinculo = VinculoDeProcesso<ISherpaSynthService>(
        ":sherpa",
        SherpaSynthService::class.java,
        { ISherpaSynthService.Stub.asInterface(it) },
    )

    override fun desconectarSeOcioso(appContext: Context) {
        vinculo.desconectarSeOcioso(appContext)
    }

    /** Sintetiza no processo isolado. Retorna `null` em sucesso, ou o motivo da falha. */
    suspend fun synthesize(
        context: Context,
        text: String,
        voiceId: String,
        outputFile: File,
        ritmo: Int? = null
    ): String? = vinculo.usar<String?>(
        cliente = this,
        context = context,
        semConexao = {
            Log.e(TAG, "Could not bind to isolated Sherpa process")
            "não foi possível conectar ao processo isolado (:sherpa)"
        },
    ) { appContext, svc ->
        val prefs = AppPrefs(appContext)
        val reduzido = prefs.paralelismoKokoroReduzido
        val ritmoEfetivo = ritmo ?: prefs.ritmo
        sintetizarConectado(appContext, svc, text, voiceId, outputFile, reduzido, ritmoEfetivo)
    }

    /** Carrega o modelo no processo isolado sem sintetizar áudio. Retorna `null` em sucesso. */
    suspend fun preAquecer(context: Context, voiceId: String): String? = vinculo.usar<String?>(
        cliente = this,
        context = context,
        semConexao = { "não foi possível conectar ao processo isolado (:sherpa)" },
    ) { appContext, svc ->
        preAquecerConectado(appContext, svc, voiceId)
    }

    private suspend fun preAquecerConectado(
        appContext: Context,
        svc: ISherpaSynthService,
        voiceId: String,
    ): String? = try {
        comVagas(reduzido = false) {
            withContext(Dispatchers.IO) {
                svc.preAquecer(voiceId).ifBlank { null }
            }
        }
    } catch (e: DeadObjectException) {
        Log.e(TAG, "Isolated Sherpa process died during prewarm (contained — app safe)", e)
        vinculo.soltar(appContext, svc)
        "o processo isolado morreu durante o pré-aquecimento"
    } catch (e: RemoteException) {
        Log.e(TAG, "Sherpa prewarm IPC error: ${e.message}", e)
        "erro de IPC com o processo isolado: ${e.message}"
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
        vinculo.soltar(appContext, svc)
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
}
