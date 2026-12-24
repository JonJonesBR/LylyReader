package com.jonjonesbr.audiobookgen.domain

/** Último audiolivro tocado, guardado para retomar pelo fone ou painel do sistema com o app encerrado. */
data class UltimoAudiobook(val caminho: String, val nome: String)

/** O que o player precisa para voltar a tocar: faixa, nome e a posição (ms) de onde continuar. */
data class Retomada(val caminho: String, val nome: String, val posicaoMs: Long)

/**
 * Decide se dá para retomar o audiolivro guardado. Não retoma sem nada guardado, se o arquivo sumiu
 * (apagado ou renomeado: a posição salva fica presa ao caminho antigo) ou se o caminho não é aceito para tocar.
 */
fun decidirRetomada(
    ultimo: UltimoAudiobook?,
    existe: Boolean,
    permitido: Boolean,
    posicaoMs: Long,
): Retomada? = ultimo
    ?.takeIf { it.caminho.isNotBlank() && existe && permitido }
    ?.let { Retomada(it.caminho, it.nome, posicaoMs.coerceAtLeast(0L)) }
