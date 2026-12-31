package com.jonjonesbr.audiobookgen.tts

import android.content.Context
import android.os.DeadObjectException
import android.os.IInterface
import android.os.RemoteException
import android.util.Log
import com.jonjonesbr.audiobookgen.service.GuidedReadingService
import com.jonjonesbr.audiobookgen.util.CrashLogWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val LIMITE_LENTO_MS = 30_000L

/** Dados da síntese para o registro de lentidão: texto, voz e um detalhe opcional (ex.: passos). */
internal class PedidoDeVoz(val texto: String, val voz: String, val detalheLog: String = "")

/** Como a chamada termina sem síntese: sem conexão, processo morto ou erro de IPC. */
internal class Desfecho<R>(
    val semConexao: () -> R,
    val processoEncerrado: () -> R,
    val erroIpc: (RemoteException) -> R,
)

/**
 * Base dos clientes de processo isolado de voz: uma chamada por vez por motor, IPC em Dispatchers.IO
 * e os erros de conexão, morte e IPC tratados do mesmo jeito. O vínculo fica no [VinculoDeProcesso].
 */
internal abstract class ClienteDeVozIsolada<T : IInterface>(
    private val nome: String,
    private val vinculo: VinculoDeProcesso<T>,
    private val chaveLento: String,
) : ClienteDeProcessoIsolado {
    private val tag = "${nome}ProcessClient"
    private val semaforo = Semaphore(1)

    /** Mensagem devolvida quando o processo morre no meio da chamada (o motor de voz tenta de novo). */
    protected abstract val mensagemProcessoEncerrado: String

    override fun desconectarSeOcioso(appContext: Context) {
        vinculo.desconectarSeOcioso(appContext)
    }

    /** Desfecho padrão das sínteses: devolve null em sucesso, ou a mensagem de erro. */
    protected fun desfechoPadrao(): Desfecho<String?> = Desfecho<String?>(
        semConexao = { "não foi possível conectar ao processo $nome" },
        processoEncerrado = { mensagemProcessoEncerrado },
        erroIpc = { "erro de IPC com o serviço $nome: ${it.message}" },
    )

    /**
     * Roda [ipc] com o serviço ligado, uma chamada por vez. O flag passado é a leitura guiada ativa,
     * lida só depois do semáforo. Com [pedido] nulo, não registra lentidão.
     */
    protected suspend fun <R> chamar(
        context: Context,
        pedido: PedidoDeVoz?,
        desfecho: Desfecho<R>,
        ipc: suspend (T, Boolean) -> R,
    ): R {
        val inicio = System.currentTimeMillis()
        return vinculo.usar(this, context, desfecho.semConexao) { appContext, svc ->
            try {
                val resultado = semaforo.withPermit {
                    withContext(Dispatchers.IO) {
                        // Lido depois do semáforo, logo antes do IPC, para não usar um valor velho da espera.
                        ipc(svc, GuidedReadingService.ativo)
                    }
                }
                if (pedido != null) registrarSeLenta(pedido, System.currentTimeMillis() - inicio)
                resultado
            } catch (error: DeadObjectException) {
                Log.e(tag, "$nome process died during call; the app process remains alive", error)
                vinculo.soltar(appContext, svc)
                desfecho.processoEncerrado()
            } catch (error: RemoteException) {
                Log.e(tag, "$nome IPC failed: ${error.message}", error)
                desfecho.erroIpc(error)
            }
        }
    }

    /** Registra síntese lenta (≥ 30 s) para diagnosticar travas intermitentes. */
    private fun registrarSeLenta(pedido: PedidoDeVoz, duracao: Long) {
        if (duracao < LIMITE_LENTO_MS) return
        Log.w(tag, "Síntese $nome lenta: $duracao ms (${pedido.texto.length} chars, voz=${pedido.voz})")
        CrashLogWriter.log(
            null,
            chaveLento,
            "duração=$duracao ms, chars=${pedido.texto.length}, voz=${pedido.voz}${pedido.detalheLog}",
        )
    }
}
