package com.jonjonesbr.audiobookgen.ui

import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.util.NetworkStatus
import com.jonjonesbr.audiobookgen.util.VoiceOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** O que o painel "Gerar audiobook" mostra no momento do clique, com o mesmo que a geração usaria. */
data class PedidoDePreviaDoInicio(
    val caminho: String,
    val voz: String,
    val motor: String,
    val ritmo: Int,
    val estilo: String
)

/**
 * Se a prévia pode mandar o trecho para fora do aparelho (pede confirmação). Do Android, a voz genérica do motor
 * e a que não está em [vozesAndroid] não informam se são locais.
 */
fun previaUsaRede(motor: String, voz: String, vozesAndroid: List<VoiceOption>): Boolean {
    val android = vozesAndroid.firstOrNull { it.id == voz }
    return NetworkStatus.engineRequiresNetwork(motor) ||
        (motor == "android" && (android == null || android.isGenerico || android.precisaInternet))
}

/** Se sem conexão a prévia com certeza não sai: só a dúvida não bloqueia, pois a voz pode ser local. */
fun previaExigeRede(motor: String, voz: String, vozesAndroid: List<VoiceOption>): Boolean =
    NetworkStatus.engineRequiresNetwork(motor) ||
        (motor == "android" && vozesAndroid.any { it.id == voz && it.precisaInternet })

enum class EstadoDaPrevia { DISPONIVEL, PREPARANDO, TOCANDO, PARADA, ERRO }

/** Ligações da [PreviaDoInicio] com o app; nos testes, motor falso. */
data class PortasDaPrevia(
    /** Mensagem de por que não dá para gerar agora (pacote, chave, conexão, conversão); nulo = pode. */
    val impedimento: suspend (PedidoDePreviaDoInicio) -> String?,
    /** Avisa o envio a um serviço remoto quando for o caso; falso = o usuário cancelou, nada é enviado. */
    val confirmarEnvio: suspend (PedidoDePreviaDoInicio) -> Boolean,
    val gerar: suspend (PedidoDePreviaDoInicio) -> ResultadoAmostra,
    val tocar: (String) -> Unit,
    val parar: () -> Unit,
    /** Verdadeiro enquanto o áudio toca; já vale logo depois de [tocar]. */
    val tocando: Flow<Boolean>,
    val tocandoAgora: () -> Boolean,
    val mensagemDeFalha: String
)

/**
 * Estados de "Ouvir trecho do início": um pedido por vez. Cancelar ou invalidar derruba a corrotina, então a
 * resposta de um pedido antigo nunca toca nem muda o estado.
 */
class PreviaDoInicio(
    private val escopo: CoroutineScope,
    private val portas: PortasDaPrevia,
    private val aoMudar: (EstadoDaPrevia, String?) -> Unit
) {
    var estado = EstadoDaPrevia.DISPONIVEL
        private set
    private var trabalho: Job? = null

    /** Clique no botão: começa, ou cancela/para o pedido em curso. */
    fun alternar(pedido: PedidoDePreviaDoInicio) {
        if (emCurso()) {
            encerrar(EstadoDaPrevia.PARADA)
        } else {
            mudar(EstadoDaPrevia.PREPARANDO)
            trabalho = escopo.launch { executar(pedido) }
        }
    }

    /** Parâmetro trocado, painel fechado, giro ou conversão: descarta o pedido e para a reprodução. */
    fun invalidar() {
        if (estado != EstadoDaPrevia.DISPONIVEL || trabalho?.isActive == true) encerrar(EstadoDaPrevia.DISPONIVEL)
    }

    private fun emCurso() = estado == EstadoDaPrevia.PREPARANDO || estado == EstadoDaPrevia.TOCANDO

    private fun encerrar(novo: EstadoDaPrevia) {
        val tocava = estado == EstadoDaPrevia.TOCANDO
        trabalho?.cancel()
        trabalho = null
        // Só para o player se o áudio é deste pedido (não derruba a amostra da lista de vozes).
        if (tocava) portas.parar()
        mudar(novo)
    }

    private suspend fun CoroutineScope.executar(pedido: PedidoDePreviaDoInicio) {
        val impedimento = portas.impedimento(pedido)
        if (impedimento != null) {
            mudar(EstadoDaPrevia.ERRO, impedimento)
        } else if (!portas.confirmarEnvio(pedido)) {
            mudar(EstadoDaPrevia.DISPONIVEL)
        } else {
            val resultado = portas.gerar(pedido)
            ensureActive()
            when (resultado) {
                is ResultadoAmostra.Falha -> mudar(EstadoDaPrevia.ERRO, resultado.mensagem)
                is ResultadoAmostra.Pronta -> reproduzir(resultado.caminho)
            }
        }
    }

    private suspend fun reproduzir(caminho: String) {
        portas.tocar(caminho)
        if (portas.tocandoAgora()) {
            mudar(EstadoDaPrevia.TOCANDO)
            portas.tocando.first { !it }
            mudar(EstadoDaPrevia.PARADA)
        } else {
            mudar(EstadoDaPrevia.ERRO, portas.mensagemDeFalha)
        }
    }

    private fun mudar(novo: EstadoDaPrevia, mensagem: String? = null) {
        estado = novo
        aoMudar(novo, mensagem)
    }
}
