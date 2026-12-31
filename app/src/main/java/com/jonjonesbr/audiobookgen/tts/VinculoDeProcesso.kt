package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.IInterface
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TEMPO_LIMITE_PADRAO_MS = 15_000L

// BIND_ABOVE_CLIENT: no MIUI, o gerenciador de segundo plano congelava o processo de voz no meio da
// síntese (binder "sent to frozen apps"). Pede ao sistema prioridade igual à do app que o usa.
private const val FLAGS_BIND = Context.BIND_AUTO_CREATE or Context.BIND_ABOVE_CLIENT

/**
 * Vínculo (`bindService`) com um processo isolado de voz. Liga sob demanda, guarda o serviço
 * enquanto vive e desfaz o vínculo em morte, recusa, tempo esgotado ou ociosidade.
 *
 * `service` e `connection` só mudam sob a trava [trava]; `unbindService` fica fora dela.
 */
internal class VinculoDeProcesso<T : IInterface>(
    private val processo: String,
    private val servico: Class<out Service>,
    private val converter: (IBinder?) -> T?,
    private val tempoLimiteMs: Long = TEMPO_LIMITE_PADRAO_MS,
    private val criarIntent: (Context) -> Intent = { ctx -> Intent(ctx, servico) },
) {
    private val trava = Any()
    private val bindMutex = Mutex()

    @Volatile private var service: T? = null
    @Volatile private var connection: ServiceConnection? = null
    private val vinculoOcioso = VinculoOcioso(processo, ::extrairConexao)

    fun desconectarSeOcioso(appContext: Context) {
        vinculoOcioso.desconectarAgoraSeOcioso(appContext)
    }

    /** Ocupa o vínculo para uma chamada: avisa os outros motores, liga, roda [bloco] e libera no fim. */
    suspend fun <R> usar(
        cliente: ClienteDeProcessoIsolado,
        context: Context,
        semConexao: () -> R,
        bloco: suspend (Context, T) -> R,
    ): R {
        val appContext = context.applicationContext
        vinculoOcioso.iniciar()
        ProcessosDeSintese.aoAtivar(cliente, appContext)
        return try {
            val svc = garantirLigado(appContext) ?: return semConexao()
            bloco(appContext, svc)
        } finally {
            vinculoOcioso.terminar(appContext)
        }
    }

    /** Serviço já ligado, se ainda estiver vivo; senão liga um novo dentro do tempo limite. */
    internal suspend fun garantirLigado(context: Context): T? =
        servicoVivo() ?: bindMutex.withLock { servicoVivo() ?: ligarNovo(context) }

    /** O processo morreu: solta o vínculo se [morto] ainda for o serviço guardado. */
    fun soltar(appContext: Context, morto: T) {
        val antiga = synchronized(trava) {
            if (service !== morto) return
            val conexao = connection
            service = null
            connection = null
            conexao
        }
        antiga?.let { conn -> runCatching { appContext.unbindService(conn) } }
    }

    /** Confere o binder: a morte pode acontecer antes de o sistema avisar por onServiceDisconnected. */
    private fun servicoVivo(): T? =
        service?.takeIf { it.asBinder().isBinderAlive }

    private suspend fun ligarNovo(context: Context): T? {
        // Vínculo antigo ainda preso (morte sem aviso): desfaz antes de ligar, para não acumular.
        extrairConexao()?.let { antiga -> runCatching { context.unbindService(antiga) } }
        return withTimeoutOrNull(tempoLimiteMs) { esperarConexao(context) }
    }

    private suspend fun esperarConexao(context: Context): T? = suspendCancellableCoroutine<T?> { continuation ->
        val conn = object : ConexaoDeSintese {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val conectado = converter(binder)
                // Vínculo abandonado (tempo esgotado ou desfeito): o serviço não é guardado.
                val aceito = synchronized(trava) {
                    if (connection === this) service = conectado
                    connection === this
                }
                if (aceito && continuation.isActive) continuation.resume(conectado)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                soltarVinculo(context, this)
                if (continuation.isActive) continuation.resume(null)
            }
        }
        synchronized(trava) { connection = conn }
        val ligou = context.bindService(criarIntent(context), conn, FLAGS_BIND)
        if (!ligou) {
            synchronized(trava) { if (connection === conn) connection = null }
            runCatching { context.unbindService(conn) }
            if (continuation.isActive) continuation.resume(null)
        }
        // Depois do bindService: se a espera já foi cancelada, o aviso roda na hora e desfaz o vínculo recém-feito.
        continuation.invokeOnCancellation { soltarVinculo(context, conn) }
    }

    /** Desfaz [conn] se ainda for o vínculo atual; o unbind fica fora da trava. */
    private fun soltarVinculo(context: Context, conn: ServiceConnection) {
        synchronized(trava) {
            if (connection === conn) {
                connection = null
                service = null
            }
        }
        runCatching { context.unbindService(conn) }
    }

    private fun extrairConexao(): ServiceConnection? = synchronized(trava) {
        val antiga = connection
        service = null
        connection = null
        antiga
    }
}
