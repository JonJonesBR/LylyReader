package com.jonjonesbr.audiobookgen.domain

import com.jonjonesbr.audiobookgen.tts.ElevenLabsTtsEngine

/** Ritmo (%) com que a comparação de vozes começa. */
const val RITMO_COMPARACAO = 100
private const val PERCENTUAL = 100f

/** Trecho e ritmo fixados para comparar vozes; vivem só na lista aberta, nunca nas preferências. */
data class Comparacao(val trecho: String, val ritmo: Int = RITMO_COMPARACAO)

/** O que se pede ao motor para ouvir uma voz. */
data class PedidoDeAmostra(val texto: String, val ritmo: Int, val comparar: Boolean)

/** Na comparação valem o trecho e o ritmo fixados; fora dela, o ritmo global e o [textoPadrao]. */
fun pedidoDaAmostra(comparacao: Comparacao?, ritmoGlobal: Int, textoPadrao: () -> String): PedidoDeAmostra =
    if (comparacao != null) {
        PedidoDeAmostra(comparacao.trecho, comparacao.ritmo, comparar = true)
    } else {
        PedidoDeAmostra(textoPadrao(), ritmoGlobal, comparar = false)
    }

/** Se o motor consegue falar no ritmo pedido. */
enum class SuporteDoRitmo { COMPLETO, SEM_AJUSTE, LIMITADO }

/**
 * Pocket e Phonon não têm controle de velocidade, e a prévia do Gemini e do OpenRouter ignora o ritmo do app.
 * A ElevenLabs só aceita uma faixa menor que a do app.
 */
fun suporteDoRitmo(motorEfetivo: String, ritmo: Int): SuporteDoRitmo = when {
    ritmo == RITMO_COMPARACAO -> SuporteDoRitmo.COMPLETO
    motorEfetivo in setOf("pocket", "phonon", "moss", "neutts", "zonos", "pokka", "gemini", "openrouter") ->
        SuporteDoRitmo.SEM_AJUSTE
    motorEfetivo == "elevenlabs" && ElevenLabsTtsEngine.velocidade(ritmo) != ritmo / PERCENTUAL ->
        SuporteDoRitmo.LIMITADO
    else -> SuporteDoRitmo.COMPLETO
}
