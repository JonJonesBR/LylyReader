package com.jonjonesbr.audiobookgen.domain

import kotlin.math.ceil

/** Tempo de escuta na velocidade atual, diferente dos tempos originais da barra de posição. */
internal data class TempoRestanteAudio(val audioMs: Long, val capituloMs: Long?)

internal fun tempoRestanteAudio(estado: PlayerState): TempoRestanteAudio? {
    val duracao = estado.duration
    val posicao = estado.currentPosition
    val velocidade = estado.speed
    // O serviço usa Int.MAX_VALUE quando a duração não está disponível. Ao concluir, volta a zero em pausa.
    val posicaoValida = duracao != Int.MAX_VALUE && posicao in 0 until duracao
    val emEscuta = estado.erroMensagem == null && (estado.isPlaying || posicao > 0)
    val velocidadeValida = velocidade.isFinite() && velocidade > 0f
    if (!posicaoValida || !emEscuta || !velocidadeValida) return null

    fun ate(fimMs: Long) = ceil((fimMs - posicao) / velocidade.toDouble()).toLong()

    // Fim exclusivo: na transição já vale o capítulo novo. Não atribui pausas entre marcas a um capítulo.
    val capitulo = estado.capitulos.lastOrNull { it.inicioMs <= posicao && posicao < it.fimMs }
    return TempoRestanteAudio(
        audioMs = ate(duracao.toLong()),
        capituloMs = capitulo?.let { ate(minOf(it.fimMs, duracao.toLong())) }
    )
}
