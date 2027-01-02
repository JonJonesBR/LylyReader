package com.jonjonesbr.audiobookgen.tts

import android.app.Service
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Erro esperado da síntese: a mensagem vai ao cliente como texto de erro, sem descartar o modelo. */
internal class ErroDeSintese(mensagem: String) : Exception(mensagem)

/** Texto de erro para o cliente. Mensagem nula ou vazia vira [padrao], porque "" significa sucesso. */
internal fun textoDeErro(mensagem: String?, padrao: String): String =
    mensagem?.takeIf { it.isNotEmpty() } ?: padrao

/**
 * Base dos serviços de voz em processo isolado. Concentra o ciclo de vida que antes se repetia em cada
 * serviço: trava do motor, contagem de chamadas, alívio ocioso, primeiro plano e limpeza sob pressão de
 * memória. Cada serviço implementa o próprio modelo e o seu binder.
 *
 * [atrasoOciosoMs]: prazo até liberar o modelo ocioso. [descartarEmErroInesperado]: um erro que não era
 * esperado pode ter deixado o modelo inconsistente, então ele é liberado. [textoPadrao]: texto de erro
 * quando a mensagem vem vazia.
 */
abstract class ServicoDeVozIsolada(
    notifId: Int,
    atrasoOciosoMs: Long = OCIOSIDADE_MODELO_MS,
    private val descartarEmErroInesperado: Boolean = false,
    private val textoPadrao: String = "erro na síntese",
) : Service() {
    private val trava = ReentrantLock()
    private val emUso = AtomicInteger(0)
    private val alivio = AlivioOciosoDeMotor(trava, emUso, atrasoOciosoMs) {
        if (temModeloCarregado()) {
            liberarModelo()
            Log.i(nomeParaLog, "Modelo ocioso liberado para devolver memória")
        }
    }
    // Primeiro plano do processo (rb-36/rb-37): ver PrimeiroPlanoDoMotor.
    private val motor = PrimeiroPlanoDoMotor(this, notifId)

    /** Nome da classe, usado nos logs. */
    protected abstract val nomeParaLog: String

    /** Há modelo carregado? Chamar sob a trava. */
    protected abstract fun temModeloCarregado(): Boolean

    /** Libera o modelo e as sessões nativas. Chamar sob a trava; sem modelo, não faz nada. */
    protected abstract fun liberarModelo()

    /** Cancela a liberação agendada. Chamar sob a trava. */
    protected fun cancelarAlivio() {
        alivio.cancelar()
    }

    /**
     * Roda uma síntese (ou clonagem) no motor: conta a chamada, mantém o primeiro plano, executa [bloco]
     * sob a trava com a prioridade de síntese e devolve o que o bloco devolver. Erro vira texto, nunca exceção.
     */
    @Suppress("TooGenericExceptionCaught")
    protected fun executar(
        paraReproducao: Boolean,
        descricao: String,
        entrarEmPrimeiroPlano: Boolean = true,
        atrasoOciosoAposMs: Long? = null,
        bloco: () -> String,
    ): String {
        emUso.incrementAndGet()
        val cancelarVigia = if (entrarEmPrimeiroPlano) vigiarSintese(this) else ({})
        if (entrarEmPrimeiroPlano) motor.comecar(paraReproducao)
        return try {
            trava.withLock { comPrioridadeDeSintese(bloco) }
        } catch (error: ErroDeSintese) {
            textoDoErroEsperado(error.message)
        } catch (error: Throwable) {
            Log.e(nomeParaLog, "$descricao falhou: ${error.message}", error)
            if (descartarEmErroInesperado) trava.withLock { liberarModelo() }
            textoDoErroInesperado(error)
        } finally {
            cancelarVigia()
            if (entrarEmPrimeiroPlano) motor.terminar()
            if (emUso.decrementAndGet() == 0) {
                trava.withLock {
                    if (temModeloCarregado()) {
                        if (atrasoOciosoAposMs != null) alivio.agendar(atrasoOciosoAposMs) else alivio.agendar()
                    }
                }
            }
        }
    }

    /** Texto de um erro esperado. O NeuTTS sobrescreve para pôr o prefixo do protocolo. */
    protected open fun textoDoErroEsperado(mensagem: String?): String = textoDeErro(mensagem, textoPadrao)

    /** Texto de um erro inesperado: a mensagem, ou o nome da exceção quando ela não tem mensagem. */
    protected open fun textoDoErroInesperado(error: Throwable): String =
        textoDeErro(error.message ?: error.javaClass.simpleName, textoPadrao)

    /** Android 15+: limite de tempo do dataSync atingido. Sai do primeiro plano sem parar o serviço. */
    final override fun onTimeout(startId: Int, fgsType: Int) {
        motor.aoTimeout()
    }

    final override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        alivio.aoTrimMemory(level)
    }

    @Suppress("DEPRECATION")
    final override fun onLowMemory() {
        super.onLowMemory()
        alivio.liberarSeOciosoAgora()
    }

    final override fun onDestroy() {
        motor.encerrar()
        alivio.cancelar()
        trava.withLock { liberarModelo() }
        super.onDestroy()
    }
}
