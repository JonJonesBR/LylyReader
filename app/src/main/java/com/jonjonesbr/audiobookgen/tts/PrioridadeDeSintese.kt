package com.jonjonesbr.audiobookgen.tts

import android.os.Process
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Prioridade (nice) da síntese de voz. Com a leitura guiada tocando, a síntese cede a CPU ao áudio: a disputa
 * entre os dois é a causa provável dos estalos ouvidos com a tela apagada depois de alguns minutos.
 *
 * Fica em 5: abaixo do normal, mas não em THREAD_PRIORITY_BACKGROUND (10). Nos núcleos lentos, uma síntese
 * presa nessa faixa demoraria demais para acompanhar o áudio.
 */
internal const val NICE_DA_SINTESE = 5

/** Nice a aplicar numa thread que está em [atual]. Nunca eleva: quem já está mais baixa fica como está. */
internal fun prioridadeAplicavel(atual: Int): Int = maxOf(atual, NICE_DA_SINTESE)

/**
 * Baixa a prioridade da thread e devolve a anterior, para a volta. Falha de leitura ou de ajuste nunca
 * derruba a síntese: no pior caso ela roda na prioridade normal.
 */
internal class ControlePrioridade(
    private val ler: () -> Int?,
    private val definir: (Int) -> Unit,
) {
    /** Baixa a thread atual para o nice da síntese. Devolve o nice anterior, ou null se não der para ler. */
    fun baixar(): Int? {
        val anterior = runCatching { ler() }.getOrNull() ?: return null
        val alvo = prioridadeAplicavel(anterior)
        if (alvo != anterior) runCatching { definir(alvo) }
        return anterior
    }

    /** Devolve a thread ao nice anterior. Sem valor anterior, não faz nada. */
    fun restaurar(anterior: Int?) {
        if (anterior != null) runCatching { definir(anterior) }
    }
}

/** Controle da thread que está executando, pela API do Android. */
internal val CONTROLE_DA_THREAD_ATUAL = ControlePrioridade(
    ler = { Process.getThreadPriority(Process.myTid()) },
    definir = { Process.setThreadPriority(it) },
)

/**
 * Roda [bloco] com a thread atual na prioridade da síntese e devolve a prioridade anterior no fim, mesmo se
 * [bloco] lançar. Threads nativas criadas dentro do bloco (ORT) herdam o nice baixado.
 */
internal inline fun <T> comPrioridadeDeSintese(bloco: () -> T): T {
    val anterior = CONTROLE_DA_THREAD_ATUAL.baixar()
    try {
        return bloco()
    } finally {
        CONTROLE_DA_THREAD_ATUAL.restaurar(anterior)
    }
}

/**
 * Acompanha a corrotina quando ela troca de thread. Os motores Kokoro e Supertonic pulam para o Dispatchers.IO
 * dentro do runBlocking: sem isto, só a thread de origem ficaria baixa e o trabalho de IO não.
 */
internal class ElementoDePrioridadeDeSintese(
    private val controle: ControlePrioridade = CONTROLE_DA_THREAD_ATUAL,
) : AbstractCoroutineContextElement(Chave), ThreadContextElement<Int> {

    override fun updateThreadContext(context: CoroutineContext): Int =
        controle.baixar() ?: SEM_PRIORIDADE_LIDA

    override fun restoreThreadContext(context: CoroutineContext, oldState: Int) {
        controle.restaurar(oldState.takeIf { it != SEM_PRIORIDADE_LIDA })
    }

    companion object Chave : CoroutineContext.Key<ElementoDePrioridadeDeSintese> {
        // Marca "não deu para ler a prioridade": nesse caso nada foi baixado e nada volta.
        private const val SEM_PRIORIDADE_LIDA = Int.MIN_VALUE
    }
}
